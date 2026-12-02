"""Rehearse old Compose deployments against the candidate image on a disposable Docker host."""
import base64
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import socket
import subprocess
import sys
from tempfile import TemporaryDirectory
import time
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen

REPOSITORY = "rafaelikaros/component_manager"
CANDIDATE = "component-vault-server:ci"
TOKEN = "isolated-upgrade-ci-token"
FIXTURE_PNG = base64.b64decode(
    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGNQaPgPAAJjAaB56d6tAAAAAElFTkSuQmCC"
)
PHOTO_KEY = hashlib.sha256(FIXTURE_PNG).hexdigest() + ".png"


def docker(*args):
    return subprocess.check_output(["docker", *args], text=True).strip()


def stage_template(source, target, web_port):
    template = source.read_text(encoding="utf-8")
    for published in ("8787:8787", "8081:80"):
        assert template.count(f'"{published}"') == 1, (source, published)
        port = published.split(":")[1]
        host_port = str(web_port) if port == "80" else ""
        template = template.replace(f'"{published}"', f'"127.0.0.1:{host_port}:{port}"')
    target.write_text(template, encoding="utf-8")


def safe_error_detail(body, secrets):
    try:
        detail = json.loads(body).get("detail")
    except (AttributeError, ValueError):
        return "No JSON error detail"

    def filtered(item, keys):
        return {key: item[key] for key in keys if isinstance(item.get(key), str)}

    if isinstance(detail, list):
        # Request validation errors can include the full input and context.
        detail = [filtered(item, ("type", "msg")) for item in detail[:5] if isinstance(item, dict)]
    elif isinstance(detail, dict):
        detail = filtered(detail, ("code", "message"))
    elif not isinstance(detail, str):
        return "No supported JSON error detail"
    message = json.dumps(detail, ensure_ascii=True)
    for secret in secrets:
        if secret:
            message = message.replace(secret, "[redacted]")
    return message[:600]


def request(base, path, payload=None, token=TOKEN, *, account_id=None, headers=None, method=None):
    if payload is None or isinstance(payload, bytes):
        body = payload
    else:
        body = json.dumps(payload).encode()
    request_headers = {"Content-Type": "application/json"}
    if token is not None:
        request_headers["Authorization"] = f"Bearer {token}"
    if account_id is not None:
        request_headers["X-Component-Vault-Account-Id"] = account_id
    request_headers.update(headers or {})
    req = Request(base + path, data=body, headers=request_headers, method=method)
    try:
        with urlopen(req, timeout=5) as response:
            return response.read(), response.headers
    except HTTPError as error:
        if path in ("/", "/health"):
            raise
        key = payload.get("api_key") if isinstance(payload, dict) else None
        secrets = (TOKEN, token, key, request_headers.get("Cookie"))
        detail = safe_error_detail(error.read(8192), secrets)
        raise RuntimeError(f"{req.get_method()} {path} returned HTTP {error.code}: {detail}") from None



def http(*args, **kwargs):
    return request(*args, **kwargs)[0]


def check_web_auth(api, web, token, identity):
    _body, cors = request(api, "/auth/session", token=None, headers={
        "Origin": web,
        "Access-Control-Request-Method": "POST",
        "Access-Control-Request-Headers": "content-type",
    }, method="OPTIONS")
    assert cors["Access-Control-Allow-Origin"] == web
    body, session = request(api, "/auth/session", {"api_key": token}, token=None, headers={"Origin": web})
    assert session["Access-Control-Allow-Origin"] == web
    assert session["Access-Control-Allow-Credentials"] == "true"
    cookie = session["Set-Cookie"].split(";", 1)[0]
    logged_in = json.loads(body)["identity"]
    assert (logged_in["server_id"], logged_in["account_id"]) == identity
    body, verified = request(api, "/auth/session", token=None, headers={"Origin": web, "Cookie": cookie})
    restored = json.loads(body)["identity"]
    assert (restored["server_id"], restored["account_id"]) == identity
    assert verified["Access-Control-Allow-Origin"] == web


def wait_http(base, path):
    deadline = time.monotonic() + 90
    while True:
        try:
            return http(base, path)
        except (URLError, OSError):
            if time.monotonic() >= deadline:
                raise
            time.sleep(1)


def check_stack(compose, version, revision, images):
    primary = "app" if "app" in images else "api"
    web = "app" if primary == "app" else "admin-web"
    api_base = "http://" + compose("port", primary, "8787")
    web_base = "http://" + compose("port", web, "80")
    health = json.loads(wait_http(api_base, "/health"))
    assert health["status"] == "ok" and health["version"].removeprefix("v") == version, health
    assert health["revision"] == revision, health
    assert b"<html" in wait_http(web_base, "/").lower()
    volumes = {}
    for service, reference in images.items():
        container = json.loads(docker("inspect", compose("ps", "-q", service)))[0]
        image = json.loads(docker("image", "inspect", reference))[0]
        assert container["Image"] == image["Id"], service
        image_revision = (image["Config"].get("Labels") or {}).get("org.opencontainers.image.revision")
        if reference != CANDIDATE:
            # The first split Web image may have no revision metadata. Its pulled
            # registry digest and exact running image ID remain visible in the log.
            assert image.get("RepoDigests"), reference
            if image_revision or not (version == "0.7.8" and service == "admin-web"):
                assert image_revision == revision, (reference, image_revision, revision)
        print(service, reference, image["Id"], image["Architecture"], image_revision, image.get("RepoDigests"), flush=True)
        for mount in container["Mounts"]:
            if mount["Destination"] in ("/data", "/state"):
                volumes[service, mount["Destination"]] = mount["Name"]
    if "updater" in images:
        assert volumes["updater", "/data"] == volumes[primary, "/data"]
        compose("exec", "-T", "updater", "python", "-c",
                "from urllib.request import urlopen; assert urlopen('http://127.0.0.1:8790/health', timeout=5).status == 200")
    return api_base, web_base, volumes


def seed(api, token, account_id, prefix, quantity):
    ts = datetime.now(timezone.utc).isoformat()
    drawer_a, drawer_b = f"{prefix}-drawer-a", f"{prefix}-drawer-b"
    component = {
        "id": f"{prefix}-component", "sku": f"{prefix.upper()}-UPGRADE-CI", "name": f"{prefix} upgrade fixture",
        "category": "CI fixtures", "package_name": "0603", "location": drawer_a,
        "quantity": quantity, "min_stock": 2, "updated_at": ts, "inventory_unit_cost": None,
        "allocations": [{"location_id": drawer_a, "quantity": quantity}],
    }
    if account_id is not None:
        component["description"] = f"本地图片：{PHOTO_KEY}"
    push = {
        "device_id": f"{prefix}-upgrade-ci", "inventory_protocol": 1, "cost_protocol": 1,
        "storage_locations": [
            {"id": drawer_a, "name": "Drawer A", "updated_at": ts},
            {"id": drawer_b, "name": "Drawer B", "updated_at": ts},
        ],
        "components": [component],
        "stock_movements": [{
            "id": f"{prefix}-inbound", "component_id": component["id"], "movement_type": "inbound",
            "quantity": quantity, "reason": "Seed isolated upgrade fixture", "happened_at": ts,
            "updated_at": ts, "location_id": drawer_a,
        }],
    }
    accepted = json.loads(http(api, "/sync/push", push, token, account_id=account_id))
    assert accepted["accepted_components"] == accepted["accepted_stock_movements"] == 1, accepted

    later = datetime.now(timezone.utc).isoformat()
    moved_quantity = 7
    push = push | {
        "storage_locations": [],
        "components": [component | {
            "base_updated_at": ts, "updated_at": later,
            "allocations": [
                {"location_id": drawer_a, "quantity": quantity - moved_quantity},
                {"location_id": drawer_b, "quantity": moved_quantity},
            ],
        }],
        "stock_movements": [{
            "id": f"{prefix}-transfer", "component_id": component["id"], "movement_type": "transfer",
            "quantity": moved_quantity, "reason": "Move to Drawer B", "happened_at": later,
            "updated_at": later, "location_id": drawer_a, "destination_location_id": drawer_b,
        }],
    }
    accepted = json.loads(http(api, "/sync/push", push, token, account_id=account_id))
    assert accepted["accepted_components"] == accepted["accepted_stock_movements"] == 1, accepted


def upload_fixture_photo(api, token, account_id):
    uploaded = json.loads(http(api, f"/sync/photos/{PHOTO_KEY}", FIXTURE_PNG, token,
                               account_id=account_id, headers={"Content-Type": "image/png"}, method="PUT"))
    assert uploaded["key"] == PHOTO_KEY and uploaded["size_bytes"] == len(FIXTURE_PNG), uploaded


def check_fixture_photo(api, token, account_id):
    assert http(api, f"/sync/photos/{PHOTO_KEY}", token=token, account_id=account_id) == FIXTURE_PNG


def snapshot(api, token):
    identity = json.loads(http(api, "/auth/me", token=token))
    data = json.loads(http(api, "/sync/pull?cursor=0", token=token, account_id=identity["account_id"]))
    return {
        "identity": (identity["server_id"], identity["account_id"]),
        "parts": sorted((p["id"], p["sku"], p["name"], p["quantity"], p["min_stock"],
                         p["package_name"], p["location"], p.get("inventory_unit_cost"),
                         sorted((a["location_id"], a["quantity"]) for a in (p["allocations"] or [])))
                        for p in data["components"]),
        "movements": sorted((m["id"], m["component_id"], m["movement_type"], m["quantity"],
                             m["location_id"], m["destination_location_id"], m["reason"])
                            for m in data["stock_movements"]),
        "locations": sorted((r["id"], r["name"], r["deleted"]) for r in data["storage_locations"]
                            if r["id"].startswith(("admin-drawer-", "user-drawer-"))),
    }


def check_seed(data, prefix, quantity):
    drawer_a, drawer_b = f"{prefix}-drawer-a", f"{prefix}-drawer-b"
    assert len(data["parts"]) == 1, data
    part = data["parts"][0]
    assert part[0] == f"{prefix}-component" and part[3] == quantity and part[6] == drawer_a, part
    assert part[-1] == [(drawer_a, quantity - 7), (drawer_b, 7)], part
    assert len(data["movements"]) == 2, data
    inbound, transfer = data["movements"]
    assert inbound[2:6] == ("inbound", quantity, drawer_a, None), inbound
    assert transfer[2:6] == ("transfer", 7, drawer_a, drawer_b), transfer
    assert data["locations"] == [(drawer_a, "Drawer A", False), (drawer_b, "Drawer B", False)]


def rehearse(baseline, version, directory):
    with_updater = version == "0.7.9"
    template = "docker-compose.hub-web-update.yml" if with_updater else "docker-compose.hub.yml"
    compose_file = directory / "compose.yml"
    env_file = directory / ".env"
    project = directory.name
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        web_port = sock.getsockname()[1]
    web_origin = f"http://127.0.0.1:{web_port}"
    old_revision = subprocess.check_output(["git", "rev-parse", f"refs/tags/v{version}^{{commit}}"], text=True).strip()
    cmd = ["compose", "-p", project, "--project-directory", str(directory), "--env-file", str(env_file),
           "-f", str(compose_file), "--profile", "web"]

    def compose(*args):
        return docker(*cmd, *args)

    def configure(source, images):
        stage_template(source, compose_file, web_port)
        env_file.write_text(
            f"API_TOKEN={TOKEN}\nCOMPONENT_VAULT_IMAGE={images.get('api', CANDIDATE)}\n"
            f"COMPONENT_VAULT_WEB_IMAGE={images.get('admin-web', CANDIDATE)}\n"
            f"COMPOSE_PROJECT_NAME={project}\nCOMPONENT_VAULT_DEPLOY_DIR={directory}\n"
            f"ADMIN_WEB_ORIGINS={web_origin}\nADMIN_WEB_URL={web_origin}\n",
            encoding="utf-8")

    old = {"api": f"{REPOSITORY}:{version}",
           "admin-web": f"{REPOSITORY}:{version if with_updater else 'web-' + version}"}
    new = {"app": CANDIDATE}
    if with_updater:
        old["updater"] = old["api"]
        new["updater"] = CANDIDATE
    backup = f"{project}-backup"
    recovered = f"{project}-recovered"
    created = []
    configure(baseline / template, old)
    try:
        compose("pull")
        compose("up", "-d", "--pull", "never", "--wait")
        api, web, old_mounts = check_stack(compose, version, old_revision, old)
        assert web == web_origin
        account = json.loads(http(api, "/admin-api/accounts", {"name": "Migration QA"}))
        user_token = account["api_token"]
        user_id = account["account_id"]
        seed(api, user_token, user_id, "user", 37)
        seed(api, TOKEN, None, "admin", 29)
        before = snapshot(api, user_token)
        admin = snapshot(api, TOKEN)
        assert before["identity"][1] != admin["identity"][1]
        check_seed(before, "user", 37)
        check_seed(admin, "admin", 29)
        upload_fixture_photo(api, user_token, user_id)
        check_fixture_photo(api, user_token, user_id)
        check_web_auth(api, web, user_token, before["identity"])
        check_web_auth(api, web, TOKEN, admin["identity"])
        data = old_mounts["api", "/data"]
        if with_updater:
            compose("exec", "-T", "updater", "touch", "/state/migration-ci")
        compose("stop")
        for volume in (backup, recovered):
            created.append(docker("volume", "create", volume))
        def copy_volume(source, dest):
            docker("run", "--rm", "--entrypoint", "cp", "-v", f"{source}:/source:ro", "-v", f"{dest}:/dest",
                   CANDIDATE, "-a", "/source/.", "/dest/")
        copy_volume(data, backup)

        configure(Path(template), new)
        compose("up", "-d", "--pull", "never", "--remove-orphans", "--wait")
        api, web, upgraded = check_stack(
            compose, os.environ.get("RELEASE_TAG", "").lstrip("v") or "source",
            os.environ["EXPECTED_REVISION"], new,
        )
        assert web == web_origin
        assert upgraded["app", "/data"] == data
        if with_updater:
            assert old_mounts["updater", "/state"] == upgraded["updater", "/state"]
            compose("exec", "-T", "updater", "test", "-f", "/state/migration-ci")
        assert snapshot(api, user_token) == before and snapshot(api, TOKEN) == admin
        check_fixture_photo(api, user_token, user_id)
        check_web_auth(api, web, user_token, before["identity"])
        check_web_auth(api, web, TOKEN, admin["identity"])
        compose("stop")
        copy_volume(backup, recovered)
        configure(baseline / template, old)
        # Explicitly assign the recovered volume to the original template's data key.
        override = directory / "rollback.yml"
        override.write_text(f"volumes:\n  component_vault_data:\n    external: true\n    name: {recovered}\n",
                            encoding="utf-8")
        cmd.extend(["-f", str(override)])
        compose("up", "-d", "--pull", "never", "--remove-orphans", "--wait")
        api, web, rollback = check_stack(compose, version, old_revision, old)
        assert web == web_origin
        assert rollback["api", "/data"] == recovered and recovered != data
        assert snapshot(api, user_token) == before and snapshot(api, TOKEN) == admin
        check_fixture_photo(api, user_token, user_id)
        check_web_auth(api, web, user_token, before["identity"])
        check_web_auth(api, web, TOKEN, admin["identity"])
        print(f"Compose {version} → app → backup rollback verified (accounts, photos, allocations, movements, API + Web).")
    except Exception:
        subprocess.run(["docker", *cmd, "logs", "--no-color", "--tail", "60"], check=False)
        raise
    finally:
        # Restore the original volume declaration for cleanup of this isolated project.
        configure(baseline / template, old)
        if "-f" in cmd[-2:]:
            del cmd[-2:]
        subprocess.run(["docker", *cmd, "down", "--volumes", "--remove-orphans"], check=True)
        for volume in created:
            docker("volume", "rm", volume)


if __name__ == "__main__":
    baseline_dir, old_version = sys.argv[1:]
    if old_version not in ("0.7.8", "0.7.9"):
        raise ValueError("Expected baseline 0.7.8 or 0.7.9")
    with TemporaryDirectory(prefix="cv-docker-upgrade-") as path:
        rehearse(Path(baseline_dir), old_version, Path(path))
