#!/usr/bin/env bash
set -Eeuo pipefail

image=${1:?usage: verify-first-run.sh IMAGE}
port=${PORT:-18788}
name="component-vault-first-run-${GITHUB_RUN_ID:-$$}"
data_dir="${RUNNER_TEMP:-${TMPDIR:-/tmp}}/component-vault-first-run-${GITHUB_RUN_ID:-$$}"
mkdir -p "$data_dir"
cleanup() { docker rm -f "$name" >/dev/null 2>&1 || true; }
trap cleanup EXIT

request() { curl --silent --show-error --max-time 5 "$@"; }
status() { curl --silent --output /dev/null --max-time 5 --write-out '%{http_code}' "$@"; }
wait_for_health() {
  for _ in $(seq 1 30); do
    if [ "$(status "http://127.0.0.1:${port}/health")" = 200 ]; then return 0; fi
    sleep 1
  done
  return 1
}
assert_status_any() {
  local actual="$1" expected
  shift
  for expected in "$@"; do [ "$actual" = "$expected" ] && return 0; done
  echo "unexpected HTTP status: $actual" >&2
  return 1
}
expect_status() {
  local expected="$1" body_file actual
  shift
  body_file="$(mktemp)"
  if ! actual="$(curl --silent --show-error --max-time 5 --output "$body_file" --write-out '%{http_code}' "$@")"; then
    echo "request failed; response body follows:" >&2
    cat "$body_file" >&2 || true
    rm -f "$body_file"
    return 1
  fi
  if [ "$actual" != "$expected" ]; then
    echo "expected HTTP status $expected, received $actual; response body follows:" >&2
    cat "$body_file" >&2 || true
    rm -f "$body_file"
    return 1
  fi
  rm -f "$body_file"
}

setup_payload='{"api_token":"ci-first-run-token","admin_username":"ci-admin","admin_password":"ci-first-run-password","admin_web_origins":["http://localhost:8081"],"web_inventory_enabled":true}'

docker run -d --name "$name" -p "127.0.0.1:${port}:8787" -v "${data_dir}:/data" "$image" >/dev/null
wait_for_health
expect_status 200 "http://127.0.0.1:${port}/setup"
request "http://127.0.0.1:${port}/setup/status" | python -c 'import json,sys; assert json.load(sys.stdin)["configured"] is False'
expect_status 401 -X POST "http://127.0.0.1:${port}/auth/ping"
expect_status 200 -X POST -H 'Content-Type: application/json' -d "$setup_payload" "http://127.0.0.1:${port}/setup/config"
assert_status_any "$(status -X POST -H 'Content-Type: application/json' -d "$setup_payload" "http://127.0.0.1:${port}/setup/config")" 401 403 409
assert_status_any "$(status "http://127.0.0.1:${port}/setup/config")" 401 403 409
test "$(status -H 'Authorization: Bearer ci-first-run-token' "http://127.0.0.1:${port}/setup/config")" = 200
test "$(status "http://127.0.0.1:${port}/setup/logs")" = 401
test "$(status -H 'Authorization: Bearer ci-first-run-token' "http://127.0.0.1:${port}/setup/logs")" = 200
test -f "$data_dir/config.json"
test -f "$data_dir/logs/server.log"
python - "$data_dir/config.json" <<'PYCONFIG'
import json
import sys

with open(sys.argv[1], encoding="utf-8") as handle:
    config = json.load(handle)
assert config["API_TOKEN"] == "ci-first-run-token"
assert config["ADMIN_USERNAME"] == "ci-admin"
assert config["ADMIN_PASSWORD_SALT"]
assert config["ADMIN_PASSWORD_HASH"]
PYCONFIG
docker restart "$name" >/dev/null
wait_for_health
request "http://127.0.0.1:${port}/setup/status" | python -c 'import json,sys; assert json.load(sys.stdin)["configured"] is True'
request -H 'Authorization: Bearer ci-first-run-token' "http://127.0.0.1:${port}/setup/config" | python -c 'import json,sys; value=json.load(sys.stdin); assert "api_token" not in value; assert value["admin_username"] == "ci-admin"; assert value["admin_password_configured"] is True; assert value["web_inventory_enabled"] is True; assert value["admin_web_origins"] == ["http://localhost:8081"]'
echo "Server first-run configuration and persistence: OK"
