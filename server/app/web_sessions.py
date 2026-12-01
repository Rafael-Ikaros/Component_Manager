"""Short-lived browser sessions backed by password or legacy API credentials."""

from __future__ import annotations

from datetime import datetime, timedelta, timezone
import hashlib
from pathlib import Path
import secrets

from .accounts import (
    ADMIN_ID, Account, _connect, _digest, _server_id, _user_path,
    authenticate, authenticate_credentials, password_session_fingerprint,
)
from .config import Settings

COOKIE_NAME = "cv_session"
SESSION_SECONDS = 12 * 60 * 60


def _now() -> datetime:
    return datetime.now(timezone.utc)


def csrf_for_token(token: str) -> str:
    return hashlib.sha256(("csrf:" + token).encode()).hexdigest()


def create_session(settings: Settings, api_key: str) -> tuple[Account, str, str]:
    account = authenticate(settings, api_key)
    if account is None:
        raise ValueError("Invalid API key.")
    if account.role != "admin" and not Path(account.database_path).is_file():
        raise ValueError("Account database is unavailable.")
    return _store_session(settings, account, _digest(api_key))


def create_password_session(settings: Settings, username: str, password: str) -> tuple[Account, str, str]:
    authenticated = authenticate_credentials(settings, username, password)
    if authenticated is None:
        raise ValueError("Invalid username or password.")
    account, fingerprint = authenticated
    if account.role != "admin" and not Path(account.database_path).is_file():
        raise ValueError("Account database is unavailable.")
    return _store_session(settings, account, fingerprint)


def _store_session(settings: Settings, account: Account, auth_fingerprint: str) -> tuple[Account, str, str]:
    token = secrets.token_urlsafe(32)
    expiry = (_now() + timedelta(seconds=SESSION_SECONDS)).isoformat()
    with _connect(settings) as connection:
        connection.execute("DELETE FROM web_sessions WHERE expires_at <= ?", (_now().isoformat(),))
        connection.execute(
            "INSERT INTO web_sessions(token_digest,account_id,key_digest,expires_at) VALUES(?,?,?,?)",
            (_digest(token), account.account_id, auth_fingerprint, expiry),
        )
    return account, token, expiry


def authenticate_session(settings: Settings, token: str | None) -> Account | None:
    if not token:
        return None
    with _connect(settings) as connection:
        row = connection.execute(
            "SELECT account_id,key_digest,expires_at FROM web_sessions WHERE token_digest = ?",
            (_digest(token),),
        ).fetchone()
        if row is None or datetime.fromisoformat(row["expires_at"]) <= _now():
            return None
        account_id = str(row["account_id"])
        saved_fingerprint = str(row["key_digest"])
        if account_id == ADMIN_ID:
            candidates = {_digest(settings.api_token)} if settings.api_token else set()
            if settings.admin_password_hash and settings.admin_password_salt:
                candidates.add(password_session_fingerprint(settings.admin_password_salt, settings.admin_password_hash))
            token_rows = connection.execute(
                "SELECT token_digest FROM account_tokens WHERE account_id=? AND active=1", (ADMIN_ID,),
            ).fetchall()
            candidates.update(str(item["token_digest"]) for item in token_rows)
            if saved_fingerprint not in candidates:
                return None
            return Account(_server_id(connection), ADMIN_ID, "Administrator", "admin", settings.database_path,
                          settings.admin_username or "admin", (), "admin")
        user = connection.execute(
            "SELECT * FROM accounts WHERE account_id = ? AND active = 1", (account_id,),
        ).fetchone()
        if user is None:
            return None
        from .accounts import _account, _permissions
        current_candidates = {str(user["token_digest"])}
        if user["password_hash"] and user["password_salt"]:
            current_candidates.add(password_session_fingerprint(str(user["password_salt"]), str(user["password_hash"])))
        token_rows = connection.execute(
            "SELECT token_digest FROM account_tokens WHERE account_id=? AND active=1", (account_id,),
        ).fetchall()
        current_candidates.update(str(item["token_digest"]) for item in token_rows)
        if saved_fingerprint not in current_candidates:
            return None
        account = _account(connection, settings, user)
        if not Path(account.database_path).is_file():
            return None
        return account


def session_expiry(settings: Settings, token: str) -> str | None:
    with _connect(settings) as connection:
        row = connection.execute("SELECT expires_at FROM web_sessions WHERE token_digest = ?", (_digest(token),)).fetchone()
        return str(row["expires_at"]) if row is not None else None


def revoke_session(settings: Settings, token: str | None) -> None:
    if not token:
        return
    with _connect(settings) as connection:
        connection.execute("DELETE FROM web_sessions WHERE token_digest = ?", (_digest(token),))
