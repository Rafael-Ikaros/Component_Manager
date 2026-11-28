#!/usr/bin/env python3
"""Verify the published Compose templates deploy API and Web in one container."""
from __future__ import annotations

import json
import os
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[2]
COMPOSE_FILES = (ROOT / "docker-compose.yml", ROOT / "docker-compose.hub.yml")
UPDATE_FILE = ROOT / "docker-compose.hub-web-update.yml"
ENV_KEYS = (
    "ADMIN_WEB_ORIGINS", "ADMIN_WEB_URL", "API_TOKEN", "CONFIG_PATH",
    "LOG_DIR", "WEB_INVENTORY_ENABLED",
)


def render(path: Path, env_file: str, overrides: dict[str, str] | None = None,
           *, extra_files: tuple[Path, ...] = (), project_name: str | None = None) -> dict:
    command = ["docker", "compose"]
    if project_name:
        command.extend(("--project-name", project_name))
    command.extend(("--project-directory", str(ROOT), "--env-file", env_file, "-f", str(path)))
    for extra in extra_files:
        command.extend(("-f", str(extra)))
    command.extend(("config", "--format", "json"))
    environment = os.environ.copy()
    for key in (*ENV_KEYS, "COMPONENT_VAULT_IMAGE", "COMPONENT_VAULT_DOCKER_CHANNEL", "COMPONENT_VAULT_DEPLOY_DIR"):
        environment.pop(key, None)
    environment.update(overrides or {})
    result = subprocess.run(command, cwd=ROOT, env=environment, check=True, capture_output=True, text=True)
    return json.loads(result.stdout)


def published_port_mappings(service: dict) -> set[str]:
    """Normalize Compose JSON port objects to host:container mappings."""
    mappings: set[str] = set()
    for port in service.get("ports", []):
        if isinstance(port, dict):
            published = port.get("published")
            target = port.get("target")
            if published is not None and target is not None:
                mappings.add(f"{published}:{target}")
        elif isinstance(port, str):
            # Keep compatibility with Compose implementations returning short syntax.
            mappings.add(port)
    return mappings


def main() -> None:
    with tempfile.TemporaryDirectory() as directory:
        fake_env = Path(directory) / "fake.env"
        fake_env.write_text(
            "API_TOKEN=compose-ci-token\nADMIN_WEB_ORIGINS=http://localhost:8081\nWEB_INVENTORY_ENABLED=true\n",
            encoding="utf-8",
        )
        for compose_file in COMPOSE_FILES:
            empty = render(compose_file, os.devnull)
            overridden = render(compose_file, str(fake_env))
            assert set(empty["services"]) == {"app"}, (compose_file.name, empty["services"].keys())
            app = empty["services"]["app"]
            app_override = overridden["services"]["app"]
            assert published_port_mappings(app) == {"8787:8787", "8081:80"}, app["ports"]
            assert any(volume.get("target") == "/data" for volume in app["volumes"])
            assert app["labels"]["io.componentvault.compose-layout"] == "single"
            assert all(app["environment"].get(key) in (None, "") for key in ENV_KEYS)
            assert app_override["environment"]["API_TOKEN"] == "compose-ci-token"
            assert app_override["environment"]["ADMIN_WEB_ORIGINS"] == "http://localhost:8081"
            assert app_override["environment"]["WEB_INVENTORY_ENABLED"] in (True, "true")
            assert not any(volume["target"] == "/var/run/docker.sock"
                           for service in empty["services"].values() for volume in service.get("volumes", []))

        # Only the Docker Hub template selects the published latest/dev channels.
        # The local-build template intentionally keeps its fixed component-vault:local image.
        for channel in ("latest", "dev"):
            selected = render(COMPOSE_FILES[1], os.devnull, {"COMPONENT_VAULT_DOCKER_CHANNEL": channel})
            image = selected["services"]["app"]["image"]
            expected = f"rafaelikaros/component_manager:{channel}"
            assert image == expected, (channel, image)

        watched = render(COMPOSE_FILES[1], os.devnull, extra_files=(ROOT / "docker-compose.watchtower.yml",))
        assert set(watched["services"]) == {"app", "watchtower"}
        assert watched["services"]["app"]["labels"]["com.centurylinklabs.watchtower.enable"] == "true"

        managed = render(UPDATE_FILE, os.devnull, {
            "COMPONENT_VAULT_DEPLOY_DIR": str(ROOT),
        }, project_name="component-vault-compose-ci")
        services = managed["services"]
        assert set(services) == {"app", "updater"}
        assert services["app"]["labels"]["io.componentvault.compose-layout"] == "single"
        assert services["app"]["environment"]["UPDATER_URL"] == "http://updater:8790"
        assert services["app"]["image"] == services["updater"]["image"]
        assert published_port_mappings(services["app"]) == {"8787:8787", "8081:80"}, services["app"]["ports"]
        updater = services["updater"]
        assert updater["command"] == ["updater"] and not updater.get("ports")
        assert any(volume["target"] == "/var/run/docker.sock" for volume in updater["volumes"])
        assert any(volume["target"] == "/data" and volume.get("read_only") for volume in updater["volumes"])
        assert any(volume["target"] == "/state" for volume in updater["volumes"])
        assert any(volume.get("target") == str(ROOT) and volume.get("source") == str(ROOT)
                   for volume in updater["volumes"])
    print("Compose single-container deployment schema: OK")


if __name__ == "__main__":
    main()
