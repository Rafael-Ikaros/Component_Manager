"""Password login, device credentials and administrator account management."""

from __future__ import annotations

from fastapi import APIRouter, Depends, HTTPException, Request, Response
from pydantic import BaseModel, Field, field_validator, model_validator

from .accounts import (
    Account, create_account, deactivate_account_for_deletion, finish_account_deletion,
    issue_account_token, list_accounts, list_account_tokens, revoke_account_token,
    rotate_key, update_account, update_account_password, authenticate_credentials,
    hash_password,
    warehouse_access, set_warehouse_access,
)
from .auth import require_admin, require_token
from .config import Settings, get_settings
from .web_sessions import (
    COOKIE_NAME, SESSION_SECONDS, authenticate_session, create_password_session,
    create_session, csrf_for_token, revoke_session, session_expiry,
)

router = APIRouter()


class SessionLogin(BaseModel):
    username: str | None = Field(default=None, min_length=1, max_length=120)
    password: str | None = Field(default=None, min_length=1, max_length=256)
    api_key: str | None = Field(default=None, min_length=1, max_length=4096)

    @model_validator(mode="after")
    def one_auth_mode(self):
        password_mode = self.username is not None or self.password is not None
        if password_mode and (not self.username or not self.password or self.api_key):
            raise ValueError("Provide username and password, or a legacy API key.")
        if not password_mode and not self.api_key:
            raise ValueError("Username and password are required.")
        return self


class DeviceTokenRequest(BaseModel):
    username: str = Field(min_length=1, max_length=120)
    password: str = Field(min_length=1, max_length=256)
    device_name: str = Field(default="Android device", min_length=1, max_length=120)


class AccountCreate(BaseModel):
    name: str = Field(min_length=1, max_length=120)
    username: str | None = Field(default=None, min_length=3, max_length=120)
    password: str | None = Field(default=None, min_length=10, max_length=256)
    role: str = "user"
    permissions: list[str] = Field(default_factory=list, max_length=32)

    @field_validator("username")
    @classmethod
    def valid_username(cls, value: str | None):
        if value is None:
            return None
        value = value.strip()
        if not value.replace("_", "").replace("-", "").replace(".", "").isalnum():
            raise ValueError("Username may contain letters, numbers, dots, underscores and hyphens.")
        return value


class AccountUpdate(BaseModel):
    name: str | None = Field(default=None, min_length=1, max_length=120)
    username: str | None = Field(default=None, min_length=3, max_length=120)
    active: bool | None = None
    role: str | None = None
    permissions: list[str] | None = Field(default=None, max_length=32)


class PasswordUpdate(BaseModel):
    current_password: str = Field(min_length=1, max_length=256)
    new_password: str = Field(min_length=10, max_length=256)


class AdminPasswordReset(BaseModel):
    password: str = Field(min_length=10, max_length=256)


class WarehouseAccessUpdate(BaseModel):
    shared: bool


@router.get("/admin-api/accounts/warehouse-access", dependencies=[Depends(require_admin)])
def get_warehouse_access(settings: Settings = Depends(get_settings)):
    return warehouse_access(settings)


@router.put("/admin-api/accounts/warehouse-access", dependencies=[Depends(require_admin)])
def put_warehouse_access(draft: WarehouseAccessUpdate, settings: Settings = Depends(get_settings)):
    return set_warehouse_access(settings, draft.shared)


def _session_payload(account: Account, token: str, expires_at: str | None = None) -> dict[str, object]:
    return {
        "identity": {
            "server_id": account.server_id, "account_id": account.account_id,
            "name": account.name, "username": account.username, "role": account.account_role if account.role != "admin" else "admin",
            "permissions": list(account.permissions),
        },
        "csrf_token": csrf_for_token(token),
        "expires_at": expires_at,
    }


def _set_session_cookie(response: Response, request: Request, token: str) -> None:
    response.set_cookie(
        COOKIE_NAME, token, max_age=SESSION_SECONDS, path="/", httponly=True,
        secure=request.url.scheme == "https", samesite="lax",
    )


@router.post("/auth/session")
def post_session(draft: SessionLogin, request: Request, response: Response,
                 settings: Settings = Depends(get_settings)) -> dict[str, object]:
    try:
        if draft.api_key:
            account, token, expiry = create_session(settings, draft.api_key)
        else:
            account, token, expiry = create_password_session(settings, draft.username or "", draft.password or "")
    except ValueError as error:
        raise HTTPException(status_code=401, detail=str(error)) from error
    _set_session_cookie(response, request, token)
    return _session_payload(account, token, expiry)


@router.post("/auth/device-token")
def post_device_token(draft: DeviceTokenRequest, settings: Settings = Depends(get_settings)) -> dict[str, object]:
    authenticated = authenticate_credentials(settings, draft.username, draft.password)
    if authenticated is None:
        raise HTTPException(status_code=401, detail="Invalid username or password.")
    account, _ = authenticated
    token = issue_account_token(settings, account.account_id, draft.device_name)
    if token is None:
        raise HTTPException(status_code=401, detail="Account is no longer active.")
    return {"account_id": account.account_id, "api_token": token, "label": draft.device_name, "administrator": account.role == "admin"}


@router.get("/auth/session")
def get_session(request: Request, settings: Settings = Depends(get_settings)) -> dict[str, object]:
    token = request.cookies.get(COOKIE_NAME)
    account = authenticate_session(settings, token)
    if account is None:
        raise HTTPException(status_code=401, detail="Session expired or revoked.")
    return _session_payload(account, token or "", session_expiry(settings, token or ""))


@router.delete("/auth/session")
def delete_session(request: Request, response: Response,
                   account: Account = Depends(require_token), settings: Settings = Depends(get_settings)) -> dict[str, bool]:
    revoke_session(settings, request.cookies.get(COOKIE_NAME))
    response.delete_cookie(COOKIE_NAME, path="/")
    return {"logged_out": True}


@router.post("/auth/password")
def change_own_password(draft: PasswordUpdate, account: Account = Depends(require_token),
                        settings: Settings = Depends(get_settings)) -> dict[str, bool]:
    authenticated = authenticate_credentials(settings, account.username, draft.current_password)
    if authenticated is None or authenticated[0].account_id != account.account_id:
        raise HTTPException(status_code=401, detail="Current password is incorrect.")
    if account.role == "admin":
        raise HTTPException(status_code=409, detail="Change the administrator password in server setup settings.")
    if not update_account_password(settings, account.account_id, draft.new_password):
        raise HTTPException(status_code=404, detail="Account not found.")
    return {"password_updated": True, "sessions_revoked": True, "device_tokens_revoked": True}


@router.get("/auth/me")
def get_identity(account: Account = Depends(require_token), settings: Settings = Depends(get_settings)) -> dict[str, object]:
    return {"server_id": account.server_id, "account_id": account.account_id,
            "name": account.name, "username": account.username, "role": account.account_role if account.role != "admin" else "admin",
            "permissions": list(account.permissions),
            "inventory_scope": account.inventory_scope or f"admin:{warehouse_access(settings)['generation']}"}


@router.get("/admin-api/accounts", dependencies=[Depends(require_admin)])
def get_accounts(settings: Settings = Depends(get_settings)) -> list[dict[str, object]]:
    return list_accounts(settings)


@router.post("/admin-api/accounts", status_code=201, dependencies=[Depends(require_admin)])
def post_account(draft: AccountCreate, settings: Settings = Depends(get_settings)) -> dict[str, object]:
    try:
        account, token = create_account(settings, draft.name, username=draft.username,
                                        password=draft.password, role=draft.role,
                                        permissions=draft.permissions or None)
    except ValueError as error:
        raise HTTPException(status_code=409, detail=str(error)) from error
    return account | {"api_token": token}


@router.patch("/admin-api/accounts/{account_id}", dependencies=[Depends(require_admin)])
def patch_account(account_id: str, draft: AccountUpdate,
                  settings: Settings = Depends(get_settings)) -> dict[str, object]:
    if not draft.model_fields_set:
        raise HTTPException(422, "Specify at least one account field.")
    try:
        account = update_account(settings, account_id, name=draft.name, username=draft.username,
                                 active=draft.active, role=draft.role, permissions=draft.permissions)
    except ValueError as error:
        raise HTTPException(status_code=409, detail=str(error)) from error
    if account is None:
        raise HTTPException(status_code=404, detail="Account not found.")
    return account


@router.post("/admin-api/accounts/{account_id}/reset-password", dependencies=[Depends(require_admin)])
def reset_account_password(account_id: str, draft: AdminPasswordReset,
                           settings: Settings = Depends(get_settings)) -> dict[str, bool]:
    if not update_account_password(settings, account_id, draft.password):
        raise HTTPException(status_code=404, detail="Account not found.")
    return {"password_updated": True, "sessions_revoked": True, "device_tokens_revoked": True}


@router.get("/admin-api/accounts/{account_id}/tokens", dependencies=[Depends(require_admin)])
def get_account_tokens(account_id: str, settings: Settings = Depends(get_settings)) -> list[dict[str, object]]:
    return list_account_tokens(settings, account_id)


@router.delete("/admin-api/accounts/{account_id}/tokens/{token_id}", dependencies=[Depends(require_admin)])
def delete_account_token(account_id: str, token_id: str, settings: Settings = Depends(get_settings)) -> dict[str, bool]:
    if not revoke_account_token(settings, account_id, token_id):
        raise HTTPException(status_code=404, detail="Active device token not found.")
    return {"revoked": True}


@router.post("/admin-api/accounts/{account_id}/rotate-key", dependencies=[Depends(require_admin)])
def post_rotate_key(account_id: str, settings: Settings = Depends(get_settings)) -> dict[str, str]:
    token = rotate_key(settings, account_id)
    if token is None:
        raise HTTPException(status_code=404, detail="Account not found.")
    return {"account_id": account_id, "api_token": token}


@router.delete("/admin-api/accounts/{account_id}", dependencies=[Depends(require_admin)])
def delete_account(account_id: str, request: Request,
                   settings: Settings = Depends(get_settings)) -> dict[str, str]:
    try:
        path = deactivate_account_for_deletion(settings, account_id)
    except ValueError as error:
        raise HTTPException(status_code=403, detail=str(error)) from error
    if path is None:
        raise HTTPException(status_code=404, detail="Account not found.")
    request.app.state.spec_enrichment_jobs.cancel_account_and_wait(account_id)
    try:
        finish_account_deletion(settings, account_id)
    except OSError as error:
        raise HTTPException(status_code=409, detail=str(error)) from error
    return {"account_id": account_id, "status": "deleted"}
