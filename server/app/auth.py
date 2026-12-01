from __future__ import annotations

from typing import Annotated
from pathlib import Path
from dataclasses import replace

from fastapi import Depends, Header, HTTPException, Request, status

from .config import Settings, get_settings
from .accounts import Account, authenticate, warehouse_access
from .web_sessions import COOKIE_NAME, authenticate_session, csrf_for_token


def require_token(
    request: Request,
    authorization: Annotated[str | None, Header()] = None,
    x_api_token: Annotated[str | None, Header()] = None,
    settings: Settings = Depends(get_settings),
) -> Account:
    token = _extract_token(authorization=authorization, x_api_token=x_api_token)
    account = authenticate(settings, token) if token else None
    if account is None and not token:
        cookie = request.cookies.get(COOKIE_NAME)
        account = authenticate_session(settings, cookie)
        if account is not None and request.method not in {"GET", "HEAD", "OPTIONS"}:
            supplied_csrf = request.headers.get("X-CSRF-Token", "")
            if not cookie or not supplied_csrf or supplied_csrf != csrf_for_token(cookie):
                raise HTTPException(status_code=403, detail="CSRF token required.")
    if account is None:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid API token",
        )
    if account.role == "admin":
        access = warehouse_access(settings)
        account = replace(account, inventory_scope=f"{'shared' if access['shared'] else 'admin'}:{access['generation']}")
    if account.role == "user" and not Path(account.database_path).is_file():
        raise HTTPException(
            status_code=503,
            detail="Account database is missing; restore it from backup before syncing.",
        )
    required = _required_permission(request)
    if required and account.role != "admin" and required not in account.permissions:
        raise HTTPException(status_code=403, detail=f"Permission required: {required}")
    return account


def require_admin(account: Account = Depends(require_token)) -> Account:
    if account.role != "admin":
        raise HTTPException(status_code=403, detail="Administrator account required.")
    return account


def require_sync_account(
    account: Account = Depends(require_token),
    x_component_vault_account_id: Annotated[str | None, Header()] = None,
) -> Account:
    if account.role == "user" and x_component_vault_account_id is None:
        raise HTTPException(status_code=409, detail="Upgrade client: account-aware sync is required.")
    if x_component_vault_account_id is not None and x_component_vault_account_id != account.account_id:
        raise HTTPException(status_code=403, detail="Sync account does not match API token.")
    return account


def _extract_token(
    authorization: str | None,
    x_api_token: str | None,
) -> str | None:
    if x_api_token:
        return x_api_token.strip()

    if authorization and authorization.startswith("Bearer "):
        return authorization.removeprefix("Bearer ").strip()

    return None


def _required_permission(request: Request) -> str | None:
    """Apply permission gates consistently to every protected API surface."""
    path = request.url.path.rstrip("/") or "/"
    method = request.method.upper()
    if path.startswith("/admin-api/accounts") or path.startswith("/setup"):
        return None  # Those routes have dedicated administrator/setup guards.
    if path.startswith("/admin-api/inventory"):
        if "/groups" in path or "/rules" in path or "/classification-migration" in path:
            return "inventory.read" if method in {"GET", "HEAD", "OPTIONS"} else "categories.manage"
        if "/movements" in path:
            return "inventory.read" if method in {"GET", "HEAD", "OPTIONS"} else "inventory.write"
        if method in {"GET", "HEAD", "OPTIONS"}:
            return "inventory.read"
        return "inventory.delete" if method == "DELETE" else "inventory.write"
    if path.startswith("/admin-api/backup"):
        return "backup.export" if method in {"GET", "HEAD", "OPTIONS"} else "backup.restore"
    if path.startswith("/admin-api/bom") or path.startswith("/sync/bom-presets"):
        if path.endswith("/issue") or "/issue/" in path:
            return "bom.issue"
        return "bom.read" if method in {"GET", "HEAD", "OPTIONS"} else "bom.write"
    if path.startswith("/admin-api/components") or path.startswith("/admin-api/storage-locations") or path.startswith("/admin-api/movements"):
        if method in {"GET", "HEAD", "OPTIONS"}:
            return "inventory.read"
        return "inventory.delete" if method == "DELETE" or "bulk-delete" in path else "inventory.write"
    if path.startswith("/admin-api/component-photos"):
        return "inventory.read"
    if path.startswith("/sync/inventory"):
        return "inventory.read" if method in {"GET", "HEAD", "OPTIONS"} else "inventory.write"
    if path.startswith("/sync/pull") or path.startswith("/sync/photos") and method == "GET":
        return "inventory.read"
    if path.startswith("/sync/push") or path.startswith("/sync/photos"):
        return "inventory.write"
    if path.startswith("/admin-api/sync"):
        return "audit.read" if ("audit" in path or "conflict" in path) else "inventory.read"
    return None
