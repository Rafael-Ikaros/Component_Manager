"""Rehearse old Compose deployments against the candidate image on a disposable Docker host."""
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import time
from urllib.error import URLError
from urllib.request import Request, urlopen

REPOSITORY = "rafaelikaros/component_manager"
CANDIDATE = "component-vault-server:ci"
TOKEN = "isolated-upgrade-ci-token"


def docker(*args):
    return subprocess.check_output(["docker", *args], text=True).strip()


def stage_template(source, target):
    template = source.read_text(encoding="utf-8")
    for published in ("8787:8787", "8081:80"):
        assert template.count(f'"{published}"') == 1, (source, published)
        port = published.split(":")[1]
        template = template.replace(f'"{published}"', f'"127.0.0.1::{port}"')
    target.write_text(template, encoding="utf-8")


def http(base, path, payload=None, token=TOKEN):
    body = json.dumps(payload).encode() if payload is not None else None
    headers = {"Authorization": f"Bearer {token}", "Content-Type": "application/json"}
    with urlopen(Request(base + path, data=body, headers=headers), timeout=5) as response:
        return response.read()


def wait_http(base, path):
    deadline = time.monotonic() + 90
    while True:
        try:
            return http(base, path)
        except (URLError, OSError):
            if time.monotonic() >= deadline:
                raise
            time.sleep(1)


def check_stack(compose, version, images):
    primary = "app" if "app" in images else "api"
    web = "app" if primary == "app" else "admin-web"
    api_base = "http://" + compose("port", primary, "8787")
    web_base = "http://" + compose("port", web, "80")
    health = json.loads(wait_http(api_base, "/health"))
    assert health["status"] == "ok" and health["version"].removeprefix("v") == version, health
    assert b"<html" in wait_http(web_base, "/").lower()
    volumes = {}
    for service, reference in images.items():
        container = json.loads(docker("inspect", compose("ps", "-q", service)))[0]
        image = json.loads(docker("image", "inspect", reference))[0]
        assert container["Image"] == image["Id"], service
        print(service, reference, image["Id"], image["Architecture"], image.get("RepoDigests"), flush=True)
        for mount in container["Mounts"]:
            if mount["Destination"] in ("/data", "/state"):
                volumes[service, mount["Destination"]] = mount["Name"]
    if "updater" in images:
        assert volumes["updater", "/data"] == volumes[primary, "/data"]
        compose("exec", "-T", "updater", "python", "-c",
                "from urllib.request import urlopen; assert urlopen('http://127.0.0.1:8790/health', timeout=5).status == 200")
    return api_base, health, volumes


def seed(api, token):
    ts = datetime.now(timezone.utc).isoformat()
    component = {
        "id": "upgrade-ci-component", "sku": "UPGRADE-CI-ONLY", "name": "Upgrade fixture",
        "category": "CI fixtures", "package_name": "0603", "location": "CI Drawer",
        "quantity": 37, "min_stock": 2, "updated_at": ts,
        "allocations": [{"location_id": "upgrade-ci-location", "quantity": 37}],
    }
    accepted = json.loads(http(api, "/sync/push", {
        "device_id": "isolated-upgrade-ci", "inventory_protocol": 1, "cost_protocol": 1,
        "storage_locations": [{"id": "upgrade-ci-location", "name": "CI Drawer", "updated_at": ts}],
        "components": [component],
        "stock_movements": [{
            "id": "upgrade-ci-inbound", "component_id": component["id"], "movement_type": "inbound",
            "quantity": 37, "reason": "Seed isolated upgrade fixture", "happened_at": ts,
            "updated_at": ts, "location_id": "upgrade-ci-location",
        }],
    }, token))
    assert accepted["accepted_components"] == accepted["accepted_stock_movements"] == 1, accepted


def snapshot(api, token):
    identity = json.loads(http(api, "/auth/me", token=token))
    data = json.loads(http(api, "/sync/pull?cursor=0", token=token))
    # New schemas may add defaults, revision numbers and a classification tree.
    # Compare the stored business fields, including every allocation and movement.
    return {
        "identity": (identity["server_id"], identity["account_id"]),
        "parts": [(p["id"], p["sku"], p["name"], p["quantity"], p["min_stock"],
                   p["package_name"], p["location"], p.get("inventory_unit_cost"),
                   sorted((a["location_id"], a["quantity"]) for a in p["allocations"]))
                  for p in data["components"]],
        "movements": [(m["id"], m["component_id"], m["movement_type"], m["quantity"], m["location_id"],
                       m["reason"]) for m in data["stock_movements"]],
        "locations": [(r["id"], r["name"]) for r in data["storage_locations"] if r["id"] == "upgrade-ci-location"],
    }


def rehearse(baseline, version, directory):
    with_updater = version == "0.7.9"
    template = "docker-compose.hub-web-update.yml" if with_updater else "docker-compose.hub.yml"
    compose_file = directory / "compose.yml"
    env_file = directory / ".env"
    project = directory.name
    cmd = ["compose", "-p", project, "--project-directory", str(directory), "--env-file", str(env_file),
           "-f", str(compose_file), "--profile", "web"]

    def compose(*args):
        return docker(*cmd, *args)

    def configure(source, images):
        stage_template(source, compose_file)
        env_file.write_text(
            f"API_TOKEN={TOKEN}\nCOMPONENT_VAULT_IMAGE={images.get('api', CANDIDATE)}\n"
            f"COMPONENT_VAULT_WEB_IMAGE={images.get('admin-web', CANDIDATE)}\n"
            f"COMPOSE_PROJECT_NAME={project}\nCOMPONENT_VAULT_DEPLOY_DIR={directory}\n",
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
        api, _, old_mounts = check_stack(compose, version, old)
        account = json.loads(http(api, "/admin-api/accounts", {"name": "Migration QA"}))
        user_token = account["api_token"]
        seed(api, user_token)
        before = snapshot(api, user_token)
        admin = snapshot(api, TOKEN)
        assert not admin["parts"] and before["identity"][1] != admin["identity"][1]
        assert len(before["parts"]) == len(before["movements"]) == len(before["locations"]) == 1
        assert before["parts"][0][3] == before["movements"][0][3] == 37
        assert before["parts"][0][-1] == [("upgrade-ci-location", 37)]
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
        api, health, upgraded = check_stack(compose, os.environ.get("RELEASE_TAG", "").lstrip("v") or "source", new)
        assert health["revision"] == os.environ["EXPECTED_REVISION"], health
        assert upgraded["app", "/data"] == data
        if with_updater:
            assert old_mounts["updater", "/state"] == upgraded["updater", "/state"]
            compose("exec", "-T", "updater", "test", "-f", "/state/migration-ci")
        assert snapshot(api, user_token) == before and snapshot(api, TOKEN) == admin
        compose("stop")
        copy_volume(backup, recovered)
        configure(baseline / template, old)
        # Explicitly assign the recovered volume to the original template's data key.
        override = directory / "rollback.yml"
        override.write_text(f"volumes:\n  component_vault_data:\n    external: true\n    name: {recovered}\n",
                            encoding="utf-8")
        cmd.extend(["-f", str(override)])
        compose("up", "-d", "--pull", "never", "--remove-orphans", "--wait")
        api, _, rollback = check_stack(compose, version, old)
        assert rollback["api", "/data"] == recovered and recovered != data
        assert snapshot(api, user_token) == before and snapshot(api, TOKEN) == admin
        print(f"Compose {version} → app → backup rollback verified (account, allocations, movements, API + Web).")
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
