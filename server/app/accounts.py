"""Account registry, password authentication and scoped API credentials."""

from __future__ import annotations

from dataclasses import dataclass, replace
from contextlib import contextmanager
import hashlib
import hmac
import json
from pathlib import Path
import secrets
import sqlite3
from collections.abc import Iterator, Sequence
from uuid import uuid4

from .config import Settings


ADMIN_ID = "admin"
PASSWORD_ITERATIONS = 310_000
DEFAULT_USER_PERMISSIONS = (
    "inventory.read", "inventory.write", "categories.manage",
    "bom.read", "bom.write", "bom.issue", "backup.export", "backup.restore",
)
ALL_PERMISSIONS = (
    "inventory.read", "inventory.write", "inventory.delete", "categories.manage",
    "bom.read", "bom.write", "bom.issue", "backup.export", "backup.restore",
    "accounts.manage", "settings.manage", "audit.read",
)


@dataclass(frozen=True)
class Account:
    server_id: str
    account_id: str
    name: str
    role: str
    database_path: str
    username: str = ""
    permissions: tuple[str, ...] = ()
    account_role: str = "user"
    inventory_scope: str = ""


@contextmanager
def _connect(settings: Settings) -> Iterator[sqlite3.Connection]:
    connection = sqlite3.connect(settings.database_path, check_same_thread=False)
    connection.row_factory = sqlite3.Row
    try:
        with connection:
            yield connection
    finally:
        connection.close()


def _digest(token: str) -> str:
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


def hash_password(password: str, salt: str | None = None) -> tuple[str, str]:
    if len(password) < 10:
        raise ValueError("Password must contain at least 10 characters.")
    actual_salt = salt or secrets.token_hex(16)
    derived = hashlib.pbkdf2_hmac(
        "sha256", password.encode("utf-8"), bytes.fromhex(actual_salt), PASSWORD_ITERATIONS,
    ).hex()
    return actual_salt, derived


def verify_password(password: str, salt: str, expected_hash: str) -> bool:
    if not password or not salt or not expected_hash:
        return False
    try:
        _, actual = hash_password(password, salt)
    except (ValueError, TypeError):
        return False
    return hmac.compare_digest(actual, expected_hash)


def password_session_fingerprint(salt: str, password_hash: str) -> str:
    return _digest(f"password:{salt}:{password_hash}")


def init_registry(settings: Settings) -> None:
    with _connect(settings) as connection:
        connection.execute("""
            CREATE TABLE IF NOT EXISTS server_identity (
                id INTEGER PRIMARY KEY CHECK (id = 1), server_id TEXT NOT NULL
            )
        """)
        connection.execute(
            "INSERT OR IGNORE INTO server_identity (id, server_id) VALUES (1, ?)",
            (str(uuid4()),),
        )
        connection.execute("""
            CREATE TABLE IF NOT EXISTS accounts (
                account_id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                name_key TEXT NOT NULL UNIQUE,
                token_digest TEXT NOT NULL UNIQUE,
                active INTEGER NOT NULL DEFAULT 1,
                database_name TEXT NOT NULL UNIQUE,
                username TEXT NOT NULL DEFAULT '',
                username_key TEXT NOT NULL DEFAULT '',
                password_salt TEXT NOT NULL DEFAULT '',
                password_hash TEXT NOT NULL DEFAULT '',
                role TEXT NOT NULL DEFAULT 'user',
                permissions_json TEXT NOT NULL DEFAULT '[]'
            )
        """)
        existing = {row["name"] for row in connection.execute("PRAGMA table_info(accounts)")}
        additions = {
            "username": "TEXT NOT NULL DEFAULT ''",
            "username_key": "TEXT NOT NULL DEFAULT ''",
            "password_salt": "TEXT NOT NULL DEFAULT ''",
            "password_hash": "TEXT NOT NULL DEFAULT ''",
            "role": "TEXT NOT NULL DEFAULT 'user'",
            "permissions_json": "TEXT NOT NULL DEFAULT '[]'",
        }
        for column, definition in additions.items():
            if column not in existing:
                connection.execute(f"ALTER TABLE accounts ADD COLUMN {column} {definition}")
        # Only accounts that predate the permissions column receive legacy
        # defaults. A stored empty list is an explicit permissions choice.
        if "permissions_json" not in existing:
            connection.execute("UPDATE accounts SET permissions_json=?", (json.dumps(DEFAULT_USER_PERMISSIONS),))
        rows = connection.execute("SELECT account_id,name FROM accounts WHERE username='' OR username_key=''").fetchall()
        for row in rows:
            username = str(row["name"])
            connection.execute(
                "UPDATE accounts SET username=CASE WHEN username='' THEN ? ELSE username END, "
                "username_key=CASE WHEN username_key='' THEN ? ELSE username_key END WHERE account_id=?",
                (username, username.casefold(), row["account_id"]),
            )
        connection.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_accounts_username ON accounts(username_key) WHERE username_key <> ''")
        connection.execute("""
            CREATE TABLE IF NOT EXISTS account_tokens (
                token_id TEXT PRIMARY KEY,
                account_id TEXT NOT NULL,
                token_digest TEXT NOT NULL UNIQUE,
                label TEXT NOT NULL DEFAULT 'Device token',
                active INTEGER NOT NULL DEFAULT 1,
                created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
                last_used_at TEXT
            )
        """)
        connection.execute("""
            CREATE TABLE IF NOT EXISTS web_sessions (
                token_digest TEXT PRIMARY KEY,
                account_id TEXT NOT NULL,
                key_digest TEXT NOT NULL,
                expires_at TEXT NOT NULL
            )
        """)
        connection.execute("""
            CREATE TABLE IF NOT EXISTS warehouse_access (
                id INTEGER PRIMARY KEY CHECK (id = 1),
                shared INTEGER NOT NULL DEFAULT 0,
                generation INTEGER NOT NULL DEFAULT 0
            )
        """)
        # The pre-sharing schema kept every account's warehouse separate.
        # Explicitly seed isolation, including if an existing table has an older
        # DEFAULT clause, but never overwrite a saved choice or its generation.
        connection.execute("INSERT OR IGNORE INTO warehouse_access(id, shared) VALUES(1, 0)")


def _server_id(connection: sqlite3.Connection) -> str:
    return str(connection.execute(
        "SELECT server_id FROM server_identity WHERE id = 1"
    ).fetchone()[0])


def _user_path(settings: Settings, account_id: str) -> str:
    return str(Path(settings.database_path).parent / "users" / f"{account_id}.db")


def warehouse_access(settings: Settings) -> dict[str, object]:
    with _connect(settings) as connection:
        row = connection.execute("SELECT shared,generation FROM warehouse_access WHERE id=1").fetchone()
        return {"shared": bool(row["shared"]), "generation": row["generation"]}


def set_warehouse_access(settings: Settings, shared: bool) -> dict[str, object]:
    # Switch routing only. Independent databases and their photos are retained;
    # deleting an account must never remove the shared administrator database.
    with _connect(settings) as connection:
        connection.execute(
            "UPDATE warehouse_access SET shared=?,generation=generation+1 WHERE id=1 AND shared<>?",
            (int(shared), int(shared)),
        )
    return warehouse_access(settings)


def user_database_paths(settings: Settings) -> list[str]:
    with _connect(settings) as connection:
        rows = connection.execute("SELECT account_id FROM accounts").fetchall()
        return [_user_path(settings, str(row["account_id"])) for row in rows]


def _permissions(raw: str | None, role: str) -> tuple[str, ...]:
    if role == "admin":
        return ALL_PERMISSIONS
    try:
        values = json.loads(raw or "[]")
    except json.JSONDecodeError:
        values = []
    if not isinstance(values, list):
        values = []
    return tuple(sorted({str(value) for value in values if str(value) in ALL_PERMISSIONS}))


def _account(connection: sqlite3.Connection, settings: Settings, row: sqlite3.Row) -> Account:
    account_id = str(row["account_id"])
    account_role = str(row["role"] or "user")
    access = connection.execute("SELECT shared,generation FROM warehouse_access WHERE id=1").fetchone()
    shared = bool(access["shared"])
    return Account(
        _server_id(connection), account_id, str(row["name"]), "user",
        settings.database_path if shared else _user_path(settings, account_id), str(row["username"] or row["name"]),
        _permissions(row["permissions_json"], account_role), account_role,
        f"{'shared' if shared else account_id}:{access['generation']}",
    )


def authenticate(settings: Settings, token: str) -> Account | None:
    if settings.api_token and secrets.compare_digest(token.encode("utf-8"), settings.api_token.encode("utf-8")):
        with _connect(settings) as connection:
            return Account(_server_id(connection), ADMIN_ID, "Administrator", "admin", settings.database_path,
                           settings.admin_username or "admin", ALL_PERMISSIONS, "admin")
    if not token:
        return None
    digest = _digest(token)
    with _connect(settings) as connection:
        admin_device = connection.execute(
            "SELECT token_id FROM account_tokens WHERE token_digest=? AND account_id=? AND active=1",
            (digest, ADMIN_ID),
        ).fetchone()
        if admin_device is not None:
            connection.execute("UPDATE account_tokens SET last_used_at=CURRENT_TIMESTAMP WHERE token_id=?", (admin_device["token_id"],))
            return Account(_server_id(connection), ADMIN_ID, "Administrator", "admin", settings.database_path,
                           settings.admin_username or "admin", ALL_PERMISSIONS, "admin")
        row = connection.execute(
            "SELECT account_id,name,username,role,permissions_json FROM accounts WHERE token_digest=? AND active=1",
            (digest,),
        ).fetchone()
        if row is None:
            row = connection.execute(
                "SELECT a.account_id,a.name,a.username,a.role,a.permissions_json,t.token_id "
                "FROM account_tokens t JOIN accounts a ON a.account_id=t.account_id "
                "WHERE t.token_digest=? AND t.active=1 AND a.active=1", (digest,),
            ).fetchone()
            if row is not None:
                connection.execute("UPDATE account_tokens SET last_used_at=CURRENT_TIMESTAMP WHERE token_id=?", (row["token_id"],))
        if row is None:
            return None
        return _account(connection, settings, row)


def authenticate_credentials(settings: Settings, username: str, password: str) -> tuple[Account, str] | None:
    username_key = username.strip().casefold()
    if not username_key or not password:
        return None
    if (settings.admin_username and username_key == settings.admin_username.casefold()
            and verify_password(password, settings.admin_password_salt, settings.admin_password_hash)):
        with _connect(settings) as connection:
            account = Account(_server_id(connection), ADMIN_ID, "Administrator", "admin", settings.database_path,
                              settings.admin_username, ALL_PERMISSIONS, "admin")
        return account, password_session_fingerprint(settings.admin_password_salt, settings.admin_password_hash)
    with _connect(settings) as connection:
        row = connection.execute(
            "SELECT * FROM accounts WHERE username_key=? AND active=1", (username_key,),
        ).fetchone()
        if row is None or not verify_password(password, str(row["password_salt"]), str(row["password_hash"])):
            return None
        account = _account(connection, settings, row)
        return account, password_session_fingerprint(str(row["password_salt"]), str(row["password_hash"]))


def issue_account_token(settings: Settings, account_id: str, label: str = "Android device") -> str | None:
    token = secrets.token_urlsafe(40)
    with _connect(settings) as connection:
        if account_id != ADMIN_ID:
            exists = connection.execute("SELECT 1 FROM accounts WHERE account_id=? AND active=1", (account_id,)).fetchone()
            if exists is None:
                return None
        connection.execute(
            "INSERT INTO account_tokens(token_id,account_id,token_digest,label) VALUES(?,?,?,?)",
            (str(uuid4()), account_id, _digest(token), label.strip()[:120] or "Device token"),
        )
    return token


def list_account_tokens(settings: Settings, account_id: str) -> list[dict[str, object]]:
    with _connect(settings) as connection:
        rows = connection.execute(
            "SELECT token_id,label,active,created_at,last_used_at FROM account_tokens WHERE account_id=? ORDER BY created_at DESC",
            (account_id,),
        ).fetchall()
    return [dict(row) | {"active": bool(row["active"])} for row in rows]


def revoke_account_token(settings: Settings, account_id: str, token_id: str) -> bool:
    with _connect(settings) as connection:
        result = connection.execute(
            "UPDATE account_tokens SET active=0 WHERE account_id=? AND token_id=? AND active=1",
            (account_id, token_id),
        )
    return result.rowcount > 0


def is_active_account(settings: Settings, account_id: str) -> bool:
    with _connect(settings) as connection:
        return connection.execute(
            "SELECT 1 FROM accounts WHERE account_id = ? AND active = 1", (account_id,),
        ).fetchone() is not None


def list_accounts(settings: Settings) -> list[dict[str, object]]:
    with _connect(settings) as connection:
        rows = connection.execute(
            "SELECT account_id,name,username,active,role,permissions_json FROM accounts ORDER BY name_key"
        ).fetchall()
        return [dict(row) | {"active": bool(row["active"]), "permissions": list(_permissions(row["permissions_json"], row["role"]))} for row in rows]


def create_account(settings: Settings, name: str, *, username: str | None = None,
                   password: str | None = None, role: str = "user",
                   permissions: Sequence[str] | None = None) -> tuple[dict[str, object], str]:
    from .database import init_db

    clean = name.strip()
    clean_username = (username or name).strip()
    if not clean or not clean_username:
        raise ValueError("Account name and username are required.")
    if role not in {"user", "manager", "operator", "viewer"}:
        raise ValueError("Only non-administrator account roles may be assigned here.")
    role_defaults = {
        "viewer": ("inventory.read", "bom.read", "backup.export"),
        "operator": ("inventory.read", "inventory.write", "bom.read", "bom.write", "bom.issue", "backup.export"),
        "manager": ("inventory.read", "inventory.write", "inventory.delete", "categories.manage", "bom.read", "bom.write", "bom.issue", "backup.export", "backup.restore"),
        "user": DEFAULT_USER_PERMISSIONS,
    }
    selected_permissions = tuple(sorted(set(permissions if permissions is not None else role_defaults[role])))
    unknown = set(selected_permissions) - set(ALL_PERMISSIONS)
    if unknown or "accounts.manage" in selected_permissions or "settings.manage" in selected_permissions:
        raise ValueError("Requested permissions are invalid or reserved for administrators.")
    initial_password = password or secrets.token_urlsafe(16)
    salt, digest = hash_password(initial_password)
    account_id = str(uuid4())
    token = secrets.token_urlsafe(32)
    path = _user_path(settings, account_id)
    Path(path).parent.mkdir(parents=True, exist_ok=True)
    if Path(path).exists():
        raise RuntimeError("Generated account database path already exists.")
    try:
        init_db(replace(settings, database_path=path), initialize_accounts=False)
        with _connect(settings) as connection:
            connection.execute(
                "INSERT INTO accounts(account_id,name,name_key,token_digest,database_name,username,username_key,"
                "password_salt,password_hash,role,permissions_json) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                (account_id, clean, clean.casefold(), _digest(token), f"{account_id}.db", clean_username,
                 clean_username.casefold(), salt, digest, role, json.dumps(selected_permissions)),
            )
    except Exception as error:
        for suffix in ("", "-wal", "-shm"):
            Path(path + suffix).unlink(missing_ok=True)
        if isinstance(error, sqlite3.IntegrityError):
            raise ValueError("Account name or username already exists.") from error
        raise
    return ({"account_id": account_id, "name": clean, "username": clean_username,
             "active": True, "role": role, "permissions": list(selected_permissions),
             "initial_password": initial_password}, token)


def update_account(settings: Settings, account_id: str, *, name: str | None = None,
                   username: str | None = None, active: bool | None = None,
                   role: str | None = None, permissions: Sequence[str] | None = None) -> dict[str, object] | None:
    with _connect(settings) as connection:
        row = connection.execute("SELECT * FROM accounts WHERE account_id=?", (account_id,)).fetchone()
        if row is None:
            return None
        clean_name = str(row["name"]) if name is None else name.strip()
        clean_username = str(row["username"] or row["name"]) if username is None else username.strip()
        enabled = bool(row["active"]) if active is None else active
        next_role = str(row["role"] or "user") if role is None else role
        next_permissions = _permissions(row["permissions_json"], next_role) if permissions is None else tuple(sorted(set(permissions)))
        if not clean_name or not clean_username:
            raise ValueError("Account name and username are required.")
        if next_role not in {"user", "manager", "operator", "viewer"}:
            raise ValueError("Invalid account role.")
        if set(next_permissions) - set(ALL_PERMISSIONS) or {"accounts.manage", "settings.manage"}.intersection(next_permissions):
            raise ValueError("Requested permissions are invalid or reserved for administrators.")
        try:
            was_enabled = bool(row["active"])
            connection.execute(
                "UPDATE accounts SET name=?,name_key=?,username=?,username_key=?,active=?,role=?,permissions_json=? WHERE account_id=?",
                (clean_name, clean_name.casefold(), clean_username, clean_username.casefold(), int(enabled), next_role,
                 json.dumps(next_permissions), account_id),
            )
            if was_enabled and not enabled:
                # A later re-enable must never resurrect old browser sessions or
                # device credentials that were valid before deactivation.
                connection.execute("DELETE FROM web_sessions WHERE account_id=?", (account_id,))
                connection.execute("UPDATE account_tokens SET active=0 WHERE account_id=?", (account_id,))
        except sqlite3.IntegrityError as error:
            raise ValueError("Account name or username already exists.") from error
    return {"account_id": account_id, "name": clean_name, "username": clean_username,
            "active": enabled, "role": next_role, "permissions": list(next_permissions)}


def revoke_admin_password_sessions_and_devices(settings: Settings) -> None:
    """Invalidate browser sessions and device tokens after admin credential changes."""
    with _connect(settings) as connection:
        connection.execute("DELETE FROM web_sessions WHERE account_id=?", (ADMIN_ID,))
        connection.execute("UPDATE account_tokens SET active=0 WHERE account_id=?", (ADMIN_ID,))


def update_account_password(settings: Settings, account_id: str, password: str) -> bool:
    salt, digest = hash_password(password)
    with _connect(settings) as connection:
        result = connection.execute(
            "UPDATE accounts SET password_salt=?,password_hash=? WHERE account_id=?",
            (salt, digest, account_id),
        )
        if result.rowcount:
            connection.execute("DELETE FROM web_sessions WHERE account_id=?", (account_id,))
            connection.execute("UPDATE account_tokens SET active=0 WHERE account_id=?", (account_id,))
    return result.rowcount > 0


def rotate_key(settings: Settings, account_id: str) -> str | None:
    token = secrets.token_urlsafe(32)
    with _connect(settings) as connection:
        result = connection.execute("UPDATE accounts SET token_digest=? WHERE account_id=?", (_digest(token), account_id))
        if result.rowcount:
            connection.execute("UPDATE account_tokens SET active=0 WHERE account_id=?", (account_id,))
    return token if result.rowcount else None


def deactivate_account_for_deletion(settings: Settings, account_id: str) -> str | None:
    if account_id == ADMIN_ID:
        raise ValueError("The administrator account cannot be deleted.")
    with _connect(settings) as connection:
        row = connection.execute("SELECT account_id FROM accounts WHERE account_id=?", (account_id,)).fetchone()
        if row is None:
            return None
        connection.execute("UPDATE accounts SET active=0 WHERE account_id=?", (account_id,))
        connection.execute("UPDATE account_tokens SET active=0 WHERE account_id=?", (account_id,))
        connection.execute("DELETE FROM web_sessions WHERE account_id=?", (account_id,))
    return _user_path(settings, account_id)


def finish_account_deletion(settings: Settings, account_id: str) -> None:
    """Remove a deactivated account's database, then its registry entry."""
    path = Path(_user_path(settings, account_id))
    if path.is_file():
        connection = sqlite3.connect(path.resolve().as_uri() + "?mode=rw", uri=True)
        try:
            busy = connection.execute("PRAGMA wal_checkpoint(TRUNCATE)").fetchone()
            if busy is not None and busy[0]:
                raise OSError("Account database is busy; retry deletion.")
        finally:
            connection.close()
    try:
        for suffix in ("-wal", "-shm", ""):
            Path(str(path) + suffix).unlink(missing_ok=True)
    except OSError as error:
        raise OSError("Account database is busy; retry deletion.") from error
    from .photos import photo_directory
    import shutil
    directory = photo_directory(str(path))
    if directory.exists():
        shutil.rmtree(directory)
    with _connect(settings) as connection:
        connection.execute("DELETE FROM account_tokens WHERE account_id=?", (account_id,))
        connection.execute("DELETE FROM web_sessions WHERE account_id=?", (account_id,))
        connection.execute("DELETE FROM accounts WHERE account_id=?", (account_id,))
