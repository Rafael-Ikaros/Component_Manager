#!/usr/bin/env bash
# Compose smoke test: one app container (API + Web) plus the optional updater.
set -euo pipefail

: "${RUNNER_TEMP:?Run this check on an isolated CI runner}"
startup_only=${SMOKE_STARTUP_ONLY:-false}
if [ "$startup_only" = false ]; then
    : "${RELEASE_TAG:?Set the just-published release tag}"
    : "${EXPECTED_REVISION:?Set the expected source SHA}"
fi
UPDATE_CHANNEL=${UPDATE_CHANNEL:-dev}
case "$UPDATE_CHANNEL" in stable|dev) ;; *) echo 'Invalid UPDATE_CHANNEL' >&2; exit 1;; esac
repository=${DOCKERHUB_IMAGE:-rafaelikaros/component_manager}
project="cv-single-container-${GITHUB_RUN_ID:-local}-$$"
deployment=$(mktemp -d "$RUNNER_TEMP/component-vault-single.XXXXXX")
export SMOKE_PROJECT=$project SMOKE_DEPLOY_DIR=$deployment UPDATE_CHANNEL
release_version=${RELEASE_TAG:-}
export SMOKE_APP_TARGET="$repository:${release_version#v}"

read -r api_port web_port < <(python - <<'PY'
import socket
with socket.socket() as api, socket.socket() as web:
    api.bind(('127.0.0.1', 0))
    web.bind(('127.0.0.1', 0))
    print(api.getsockname()[1], web.getsockname()[1])
PY
)
export SMOKE_API_BASE="http://127.0.0.1:$api_port"
export SMOKE_WEB_BASE="http://127.0.0.1:$web_port"

before_image=$repository:updater-smoke-before
if [ "$startup_only" = true ]; then
    before_image=component-vault-server:ci
else
    docker tag component-vault-server:ci "$before_image"
    python - "$repository" <<'PY'
import os
from pathlib import Path
import shlex
import sys

source = Path('tools/deployment/switch-channel.sh').read_text(encoding='utf-8').splitlines()
needle = 'app_image=$official_repository:$image_channel'
if source.count(needle) != 1:
    raise SystemExit('Expected exactly one single-container image selection in switch-channel.sh')
replacement = 'app_image=' + shlex.quote(os.environ['SMOKE_APP_TARGET'])
source[source.index(needle)] = replacement
target = Path(os.environ['SMOKE_DEPLOY_DIR']) / 'switch-channel.sh'
target.write_text('\n'.join(source) + '\n', encoding='utf-8')
PY
fi
if [ "$startup_only" = true ]; then
    cp tools/deployment/switch-channel.sh "$deployment/switch-channel.sh"
fi

cat > "$deployment/.env" <<EOF
COMPOSE_PROJECT_NAME=$project
COMPONENT_VAULT_DEPLOY_DIR=$deployment
COMPONENT_VAULT_IMAGE=$before_image
API_TOKEN=ci-online-update-token
EOF
cat > "$deployment/compose.yml" <<'YAML'
services:
  app:
    image: ${COMPONENT_VAULT_IMAGE}
    labels:
      io.componentvault.compose-layout: single
    environment:
      API_TOKEN: ${API_TOKEN}
      DATABASE_PATH: /data/component_vault.db
      UPDATER_URL: http://updater:8790
      UPDATE_TOKEN_FILE: /data/.updater-token
    ports:
      - "127.0.0.1:${SMOKE_API_PORT}:8787"
      - "127.0.0.1:${SMOKE_WEB_PORT}:80"
    volumes:
      - component_vault_data:/data
  updater:
    image: ${COMPONENT_VAULT_IMAGE}
    command: [updater]
    environment:
      UPDATE_PROJECT_NAME: ${COMPOSE_PROJECT_NAME}
      UPDATE_TOKEN_FILE: /data/.updater-token
      UPDATE_HELPER_PATH: /ci/switch-channel.sh
    volumes:
      - /var/run/docker.sock:/var/run/docker.sock
      - component_vault_data:/data:ro
      - component_vault_updater_state:/state
      - ${COMPONENT_VAULT_DEPLOY_DIR}:${COMPONENT_VAULT_DEPLOY_DIR}:rw
      - ${COMPONENT_VAULT_DEPLOY_DIR}/switch-channel.sh:/ci/switch-channel.sh:ro
volumes:
  component_vault_data:
  component_vault_updater_state:
YAML

export SMOKE_API_PORT=$api_port SMOKE_WEB_PORT=$web_port
compose=(docker compose --project-name "$project" --project-directory "$deployment" --env-file "$deployment/.env" -f "$deployment/compose.yml")
cleanup() {
    result=$?
    trap - EXIT INT TERM
    if [ "$result" -ne 0 ]; then "${compose[@]}" logs --no-color || true; fi
    "${compose[@]}" down --volumes --remove-orphans || true
    exit "$result"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
"${compose[@]}" up -d --pull never

python - <<'PY'
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import subprocess
import sys
import time
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen

base = os.environ['SMOKE_API_BASE']
web = os.environ['SMOKE_WEB_BASE']
directory = Path(os.environ['SMOKE_DEPLOY_DIR'])
compose = ['docker', 'compose', '--project-name', os.environ['SMOKE_PROJECT'],
           '--project-directory', str(directory), '--env-file', str(directory / '.env'),
           '-f', str(directory / 'compose.yml')]
headers = {'Authorization': 'Bearer ci-online-update-token', 'Content-Type': 'application/json'}

def request(path, data=None):
    body = json.dumps(data).encode() if data is not None else None
    with urlopen(Request(base + path, data=body, headers=headers), timeout=8) as response:
        return json.load(response)

def wait_for(action, description, timeout=480):
    deadline = time.monotonic() + timeout
    last_problem = ''
    while time.monotonic() < deadline:
        try:
            value = action()
            if value is not None:
                return value
        except HTTPError as error:
            if error.code not in (502, 503): raise
            last_problem = str(error)
        except (OSError, URLError) as error:
            last_problem = str(error)
        time.sleep(1)
    raise AssertionError(f'{description} timed out. {last_problem}')

def container(service='app'):
    result = subprocess.check_output([*compose, 'ps', '-q', service], text=True).strip()
    assert result, f'{service} is missing'
    return result

def inspect(container_id):
    return json.loads(subprocess.check_output(['docker', 'inspect', container_id], text=True))[0]

def data_source(container_id):
    return next(mount['Source'] for mount in inspect(container_id)['Mounts'] if mount['Destination'] == '/data')

def web_ready():
    with urlopen(web, timeout=5) as response:
        assert response.status == 200
    return True

wait_for(lambda: request('/health'), 'Initial API startup')
wait_for(web_ready, 'Initial Web startup')
status = wait_for(lambda: request('/admin-api/server-update/status'), 'Updater token handshake')
assert status['enabled'], status
before_app, before_updater = container('app'), container('updater')
assert inspect(before_app)['Image'] == inspect(before_updater)['Image'], 'App and updater must use the same release image'
app_config = inspect(before_app)['Config']
assert app_config['Cmd'] == ['all'], app_config
assert set(app_config['ExposedPorts']) >= {'80/tcp', '8787/tcp'}, app_config
if os.environ['SMOKE_STARTUP_ONLY'] == 'true':
    assert len(subprocess.check_output([*compose, 'ps', '-q'], text=True).splitlines()) == 2
    print('Compose startup: a single app container serves API and Web; optional updater is separate.')
    sys.exit(0)

original_mount = data_source(before_app)
original_ports = inspect(before_app)['HostConfig']['PortBindings']
timestamp = datetime.now(timezone.utc).isoformat()
fixture = {
    'id': 'updater-ci-component', 'sku': 'UPDATER-CI-ONLY',
    'name': 'Updater CI fixture', 'category': 'CI fixtures', 'package_name': '0603',
    'location': 'CI Drawer', 'quantity': 37, 'min_stock': 2, 'updated_at': timestamp,
    'allocations': [{'location_id': 'updater-ci-location', 'quantity': 37}],
}
accepted = request('/sync/push', {
    'device_id': 'isolated-updater-ci', 'inventory_protocol': 1,
    'storage_locations': [{'id': 'updater-ci-location', 'name': 'CI Drawer', 'updated_at': timestamp}],
    'components': [fixture],
})
assert accepted['accepted_components'] == 1, accepted
snapshot = request('/sync/pull?cursor=0')
before_component = next(item for item in snapshot['components'] if item['id'] == fixture['id'])
job_id = 'ci-real-single-container-update'
job = wait_for(lambda: request('/admin-api/server-update/jobs', {
    'channel': os.environ['UPDATE_CHANNEL'], 'request_id': job_id,
}), 'Update submission')
assert job['id'] == job_id, job

def completed_job():
    job = request('/admin-api/server-update/jobs/' + job_id)
    assert job['status'] != 'failed', job
    return job if job['status'] == 'succeeded' else None

job = wait_for(completed_job, 'Real Compose update')
health = request('/health')
expected_version = os.environ['RELEASE_TAG'].removeprefix('v')
assert health['version'].removeprefix('v') == expected_version, health
assert health['revision'] == os.environ['EXPECTED_REVISION'], health
assert job['target_version'].removeprefix('v') == expected_version, job
after_app, after_updater = container('app'), container('updater')
assert after_app != before_app, 'Single app container was not replaced'
assert after_updater == before_updater, 'Updater must remain running during application replacement'
assert data_source(after_app) == original_mount, 'App /data mount source changed'
assert inspect(after_app)['HostConfig']['PortBindings'] == original_ports, 'Published ports changed'
after_snapshot = request('/sync/pull?cursor=0')
after_component = next(item for item in after_snapshot['components'] if item['id'] == fixture['id'])
assert after_component == before_component, (before_component, after_component)
wait_for(web_ready, 'Updated Web startup')
channel = 'dev' if os.environ['UPDATE_CHANNEL'] == 'dev' else 'latest'
lines = (directory / '.env').read_text().splitlines()
assert f'COMPONENT_VAULT_DOCKER_CHANNEL={channel}' in lines
assert f'COMPONENT_VAULT_IMAGE={os.environ["SMOKE_APP_TARGET"]}' in lines
assert not any(line.startswith('COMPONENT_VAULT_WEB_IMAGE=') for line in lines)
print('Single-container Web update: one app container replaced, updater retained, API/Web healthy, /data and ports preserved.')
PY
