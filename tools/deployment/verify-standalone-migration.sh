#!/usr/bin/env bash
# Exercise a NAS-style deployment with a bind mount and individually created containers.
set -euo pipefail

old=rafaelikaros/component_manager:0.7.9-dev.31
# Release source revision used for the historical Docker Hub manifest.
old_revision=11c6a99c3d0c80703e96f68c7c5ecb7a5bddc18b
candidate=component-vault-server:ci
root=$(mktemp -d)
mkdir "$root/data" "$root/backup" "$root/recovered"
token="migration-fixture-$(basename "$root")"
containers=()
web_port=$(python -c 'import socket; s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1])')
web_origin="http://127.0.0.1:$web_port"
web_binding="127.0.0.1:$web_port:80"
api_env=(-e "API_TOKEN=$token" -e "ADMIN_WEB_ORIGINS=$web_origin" -e "ADMIN_WEB_URL=$web_origin")

cleanup() {
  if (( ${#containers[@]} )); then
    docker rm -f "${containers[@]}" >/dev/null 2>&1 || true
  fi
  # Only the new temporary directory is mounted here. Allow the runner to
  # remove SQLite files and subdirectories created by the container user.
  if [[ -d "$root" ]]; then
    docker run --rm --entrypoint chown -v "$root:/test" "$old" -R "$(id -u):$(id -g)" /test >/dev/null || true
    rm -rf -- "$root"
  fi
}
trap cleanup EXIT

run_container() {
  id=$(docker run -d "$@")
  containers+=("$id")
}
address() { printf 'http://%s' "$(docker port "$1" "$2"/tcp)"; }
ready() { curl -fsS --max-time 3 --retry 40 --retry-delay 1 --retry-all-errors "$1"; }
inventory() {
  curl -fsS --max-time 15 -H "Authorization: Bearer $token" "$1/sync/pull?cursor=0" |
    jq -ec '{
      stock: [.components[] | select(.id=="cli-fixture") | {sku,quantity,location,allocations}],
      movements: [.stock_movements[] | select(.component_id=="cli-fixture") | {id,quantity,movement_type,location_id,destination_location_id}]
    }'
}
html() {
  local document
  document=$(ready "$1/")
  grep -Eiq '<(!doctype html|html[ >])' <<< "$document"
}

verify_web_api() {
  local api=$1 web=$2 headers="$root/headers" cookie="$root/session" identity
  test "$web" = "$web_origin"
  html "$web"
  curl -fsS --max-time 5 -o /dev/null -D "$headers" -X OPTIONS \
    -H "Origin: $web" -H 'Access-Control-Request-Method: POST' \
    -H 'Access-Control-Request-Headers: content-type' "$api/auth/session"
  tr -d '\r' < "$headers" | grep -Fix "access-control-allow-origin: $web" >/dev/null
  identity=$(jq -nc --arg key "$token" '{api_key:$key}' |
    curl -fsS --max-time 5 -D "$headers" -c "$cookie" -H "Origin: $web" \
      -H 'Content-Type: application/json' --data-binary @- "$api/auth/session" |
    jq -ec '.identity | select(.role == "admin") | [.server_id,.account_id]')
  tr -d '\r' < "$headers" | grep -Fix "access-control-allow-origin: $web" >/dev/null
  tr -d '\r' < "$headers" | grep -Fix 'access-control-allow-credentials: true' >/dev/null
  curl -fsS --max-time 5 -D "$headers" -b "$cookie" -H "Origin: $web" "$api/auth/session" |
    jq -e --argjson expected "$identity" '[.identity.server_id,.identity.account_id] == $expected' >/dev/null
  tr -d '\r' < "$headers" | grep -Fix "access-control-allow-origin: $web" >/dev/null
}

verify_old_health() {
  ready "$1/health" | jq -e --arg revision "$old_revision" \
    '(.version | ltrimstr("v")) == "0.7.9-dev.31" and .revision == $revision' >/dev/null
}

docker pull "$old"
test "$(docker image inspect -f '{{index .Config.Labels "io.componentvault.image-layout"}}' "$old")" = unified
test "$(docker image inspect -f '{{index .Config.Labels "org.opencontainers.image.revision"}}' "$old")" = "$old_revision"
docker image inspect -f 'Historical image {{.Id}} {{.Architecture}} {{json .RepoDigests}}' "$old"
test "$(docker image inspect -f '{{index .Config.Labels "io.componentvault.image-layout"}}' "$candidate")" = single

run_container -p 127.0.0.1::8787 "${api_env[@]}" -v "$root/data:/data" "$old" api
api_id=$id
run_container -p "$web_binding" "$old" web
web_id=$id
api=$(address "$api_id" 8787)
verify_old_health "$api"
verify_web_api "$api" "$(address "$web_id" 80)"
API_BASE="$api" FIXTURE_TOKEN="$token" python -c '
import json, os, runpy, sys
http = runpy.run_path("tools/deployment/verify-v078-upgrade.py")["http"]
accepted = json.loads(http(os.environ["API_BASE"], "/sync/push", json.load(sys.stdin), os.environ["FIXTURE_TOKEN"]))
assert accepted["accepted_components"] == accepted["accepted_stock_movements"] == 1, accepted
' <<'JSON'
{"device_id":"cli-migration-test","inventory_protocol":1,"cost_protocol":1,"storage_locations":[{"id":"cli-bin","name":"Drawer A","updated_at":"2025-01-01T00:00:00Z"}],"components":[{"id":"cli-fixture","sku":"CLI-TEST","name":"Test resistor","category":"Resistor","package_name":"0603","quantity":7,"min_stock":1,"inventory_unit_cost":null,"location":"Drawer A","allocations":[{"location_id":"cli-bin","quantity":7}],"updated_at":"2025-01-01T00:00:00Z"}],"stock_movements":[{"id":"cli-receipt","component_id":"cli-fixture","movement_type":"inbound","quantity":7,"reason":"Fixture","location_id":"cli-bin","happened_at":"2025-01-01T00:00:00Z","updated_at":"2025-01-01T00:00:00Z"}]}
JSON
before=$(inventory "$api")
jq -e '.stock[0].quantity==7 and .stock[0].allocations[0].quantity==7 and .movements[0].location_id=="cli-bin"' <<< "$before" >/dev/null

docker stop "$web_id" "$api_id" >/dev/null
docker cp "$api_id:/data/." "$root/backup"
test -s "$root/backup/component_vault.db"

run_container -p 127.0.0.1::8787 -p "$web_binding" "${api_env[@]}" -v "$root/data:/data" "$candidate"
app_id=$id
api=$(address "$app_id" 8787)
ready "$api/health" | jq -e --arg revision "$(git rev-parse HEAD)" '.status=="ok" and .revision==$revision' >/dev/null
verify_web_api "$api" "$(address "$app_id" 80)"
test "$(inventory "$api")" = "$before"
docker stop "$app_id" >/dev/null

# The old binary sees a copy of its own backup, never the migrated database.
docker run --rm --entrypoint cp -v "$root/backup:/backup:ro" -v "$root/recovered:/restored" "$old" -a /backup/. /restored/
run_container -p 127.0.0.1::8787 "${api_env[@]}" -v "$root/recovered:/data" "$old" api
api=$(address "$id" 8787)
run_container -p "$web_binding" "$old" web
verify_old_health "$api"
verify_web_api "$api" "$(address "$id" 80)"
test "$(inventory "$api")" = "$before"
echo "Standalone API + Web → app and backup rollback passed (bind mount, quantity, allocations and movement)."
