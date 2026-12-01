#!/bin/sh
# Switch an official Component Vault Compose deployment while preserving /data.
set -eu
set -f
umask 077

usage() {
    cat <<'EOF'
Usage: sh switch-channel.sh --project-name NAME [--channel stable|dev] [--dry-run]

Switch a Compose deployment to the selected release channel.
New deployments use one `app` container for both API and Web.
Legacy `api` + `admin-web` projects remain supported for migration.
  --project-name NAME   Existing Compose project name (required).
  --channel stable|dev  Stable uses latest; development uses dev.
  --dry-run             Show the plan without changing files or containers.
  --result-file PATH    Write release metadata after success (for updater).
  --require-web-update  Require a release containing the unified Web console.
  -h, --help            Show this help.

Original Compose files, .env, ports and volumes are preserved. No volumes are removed.
EOF
}
fail() { printf '%s\n' "Error: $*" >&2; exit 1; }
project= channel= dry_run=false result_file= require_web_update=false
while [ "$#" -gt 0 ]; do
    case "$1" in
        --project-name|--channel|--result-file)
            [ "$#" -ge 2 ] || fail "$1 requires a value; see --help."
            case "$1" in
                --project-name) project=$2 ;;
                --channel) channel=$2 ;;
                --result-file) result_file=$2 ;;
            esac
            shift 2 ;;
        --dry-run) dry_run=true; shift ;;
        --require-web-update) require_web_update=true; shift ;;
        -h|--help) usage; exit 0 ;;
        *) fail "Unknown option: $1; see --help." ;;
    esac
done
[ -n "$project" ] || fail '--project-name is required.'
if [ -z "$channel" ]; then
    [ -t 0 ] || fail 'Non-interactive use requires --channel stable or --channel dev.'
    printf '1) Stable (latest)\n2) Development (dev)\nSelect channel [1/2]: ' >&2
    read -r selection || fail 'Channel selection cancelled.'
    case "$selection" in 1|stable) channel=stable ;; 2|dev) channel=dev ;; *) fail 'Invalid selection.' ;; esac
fi
case "$channel" in stable) image_channel=latest ;; dev) image_channel=dev ;; *) fail '--channel must be stable or dev.' ;; esac
[ "$dry_run" = true ] || { [ -z "$result_file" ] || rm -f "$result_file"; }
command -v docker >/dev/null 2>&1 || fail 'Docker CLI is required.'
docker compose version >/dev/null || fail 'Docker Compose v2 is required.'

# Prefer the new single-container service. Fall back to the historical API role.
app_ids=$(docker ps -aq --filter "label=com.docker.compose.project=$project" --filter 'label=com.docker.compose.service=app')
api_ids=$(docker ps -aq --filter "label=com.docker.compose.project=$project" --filter 'label=com.docker.compose.service=api')
if [ -n "$app_ids" ]; then
    set -- $app_ids
    [ "$#" -eq 1 ] || fail "Multiple app containers found for $project."
    app_id=$1
    primary_service=app
    compose_layout=single
    split_web=false
else
    [ -n "$api_ids" ] || fail "No app or API container found for Compose project $project."
    set -- $api_ids
    [ "$#" -eq 1 ] || fail "Multiple API containers found for $project."
    app_id=$1
    primary_service=api
    compose_layout=$(docker inspect --format '{{ index .Config.Labels "io.componentvault.compose-layout" }}' "$app_id")
    split_web=false
fi
working_dir=$(docker inspect --format '{{ index .Config.Labels "com.docker.compose.project.working_dir" }}' "$app_id")
config_files=$(docker inspect --format '{{ index .Config.Labels "com.docker.compose.project.config_files" }}' "$app_id")
[ -d "$working_dir" ] || fail 'Original Compose working directory is unavailable.'
[ -n "$config_files" ] && [ "$config_files" != '<no value>' ] || fail 'Container has no original Compose file labels.'
env_file=$working_dir/.env
[ -f "$env_file" ] || fail "Original .env is missing: $env_file"

official_repository=rafaelikaros/component_manager
verify_official_image() {
    current_image=$(docker inspect --format '{{.Config.Image}}' "$1")
    case "$current_image" in "$official_repository":*|"$official_repository"@*) ;; *) fail "Only official $official_repository images are supported by this helper." ;; esac
}
verify_official_image "$app_id"
web_ids=$(docker ps -aq --filter "label=com.docker.compose.project=$project" --filter 'label=com.docker.compose.service=admin-web')
if [ "$primary_service" = api ] && [ -n "$web_ids" ]; then
    set -- $web_ids
    [ "$#" -eq 1 ] || fail "Multiple Web containers found for $project."
    verify_official_image "$1"
    split_web=true
fi

set -- docker compose --project-name "$project" --project-directory "$working_dir"
old_ifs=$IFS; IFS=,
for compose_file in $config_files; do
    [ -f "$compose_file" ] || fail "Original Compose file is missing: $compose_file"
    set -- "$@" -f "$compose_file"
done
IFS=$old_ifs
if [ "$split_web" = true ]; then set -- "$@" --profile web; fi

app_image=$official_repository:$image_channel
web_image=$official_repository:web-$image_channel
if [ "$primary_service" = api ] && [ "$compose_layout" = unified ]; then web_image=$app_image; fi
if [ "$primary_service" = app ]; then web_image=$app_image; fi
printf 'Project: %s\nEnvironment: %s\nChannel: %s\nImage: %s\n' "$project" "$env_file" "$channel" "$app_image" >&2
if [ "$primary_service" = app ]; then
    printf 'Services: app (API + Web in one container)\n' >&2
elif [ "$split_web" = true ]; then
    printf 'Services: api admin-web (legacy split deployment)\n' >&2
else
    printf 'Services: api (Web not deployed)\n' >&2
fi
[ "$dry_run" = false ] || { printf 'Dry run: no files, images or containers changed.\n'; exit 0; }

candidate=$(mktemp "$working_dir/.env.channel.XXXXXX")
completed=false
cleanup() { [ -z "$candidate" ] || rm -f "$candidate"; if [ "$completed" = false ] && [ -n "$result_file" ]; then rm -f "$result_file"; fi; }
trap cleanup 0
trap 'exit 129' HUP; trap 'exit 130' INT; trap 'exit 143' TERM
cp -p "$env_file" "$candidate" || fail 'Could not preserve .env permissions.'
if [ "$primary_service" = app ]; then
    awk -v channel="$image_channel" -v image="$app_image" '
        /^[[:space:]]*(export[[:space:]]+)?COMPONENT_VAULT_(DOCKER_CHANNEL|IMAGE|WEB_IMAGE)[[:space:]]*=/ { next }
        { print }
        END { print "COMPONENT_VAULT_DOCKER_CHANNEL=" channel; print "COMPONENT_VAULT_IMAGE=" image }
    ' "$env_file" > "$candidate"
else
    awk -v channel="$image_channel" -v api="$app_image" -v web="$web_image" '
        /^[[:space:]]*(export[[:space:]]+)?COMPONENT_VAULT_(DOCKER_CHANNEL|IMAGE|WEB_IMAGE)[[:space:]]*=/ { next }
        { print }
        END { print "COMPONENT_VAULT_DOCKER_CHANNEL=" channel; print "COMPONENT_VAULT_IMAGE=" api; print "COMPONENT_VAULT_WEB_IMAGE=" web }
    ' "$env_file" > "$candidate"
fi
unset COMPONENT_VAULT_DOCKER_CHANNEL COMPONENT_VAULT_IMAGE COMPONENT_VAULT_WEB_IMAGE
images=$("$@" --env-file "$candidate" config --images "$primary_service" 2>/dev/null) || fail 'Could not resolve the image from the original Compose configuration.'
printf '%s\n' "$images" | grep -F -x "$app_image" >/dev/null || fail "The $primary_service image is hardcoded. Use COMPONENT_VAULT_IMAGE in the Compose file."
if [ "$split_web" = true ]; then
    web_images=$("$@" --env-file "$candidate" config --images admin-web 2>/dev/null) || fail 'Could not resolve the Web image.'
    printf '%s\n' "$web_images" | grep -F -x "$web_image" >/dev/null || fail 'The Web image is hardcoded; use COMPONENT_VAULT_WEB_IMAGE.'
fi
printf 'Stage: pulling\n' >&2
if [ "$split_web" = true ]; then
    "$@" --env-file "$candidate" pull api admin-web || fail 'Image pull failed; running containers and .env were not changed.'
else
    "$@" --env-file "$candidate" pull "$primary_service" || fail 'Image pull failed; running container and .env were not changed.'
fi

if [ "$compose_layout" = single ]; then
    target_layout=$(docker image inspect --format '{{ index .Config.Labels "io.componentvault.image-layout" }}' "$app_image")
    [ "$target_layout" = single ] || fail 'TARGET_IMAGE_LAYOUT_UNSUPPORTED: Target image is not a single-container release.'
fi
if [ "$require_web_update" = true ]; then
    capability=$(docker image inspect --format '{{ index .Config.Labels "io.componentvault.server-update" }}' "$app_image")
    [ "$capability" = 1 ] || fail 'TARGET_WEB_UPDATE_UNSUPPORTED: Target image does not support the updater.'
fi
version=$(docker image inspect --format '{{ index .Config.Labels "org.opencontainers.image.version" }}' "$app_image")
revision=$(docker image inspect --format '{{ index .Config.Labels "org.opencontainers.image.revision" }}' "$app_image")
case "$version" in ''|'<no value>') fail 'Target image has no release version label.' ;; esac
case "$revision" in ''|'<no value>') fail 'Target image has no release revision label.' ;; esac
if [ "$split_web" = true ]; then
    web_version=$(docker image inspect --format '{{ index .Config.Labels "org.opencontainers.image.version" }}' "$web_image")
    web_revision=$(docker image inspect --format '{{ index .Config.Labels "org.opencontainers.image.revision" }}' "$web_image")
    [ "$version $revision" = "$web_version $web_revision" ] || fail 'API and Web image releases do not match.'
fi
backup=$env_file.before-channel-$(date +%Y%m%dT%H%M%S).$$
cp -p "$env_file" "$backup" || fail 'Could not back up .env.'
mv "$candidate" "$env_file"
candidate=
printf 'Stage: recreating\n' >&2
if [ "$split_web" = true ]; then
    "$@" --env-file "$env_file" up -d --no-deps --no-build --pull never api admin-web || fail "Service recreation failed. Previous .env backup: $backup"
else
    "$@" --env-file "$env_file" up -d --no-deps --no-build --pull never "$primary_service" || fail "Service recreation failed. Previous .env backup: $backup"
fi
if [ -n "$result_file" ]; then
    has_web=false; layout=split
    if [ "$primary_service" = app ] || [ "$split_web" = true ]; then has_web=true; fi
    [ "$primary_service" = app ] && layout=single || true
    printf '%s\n%s\n%s\n%s\n' "$version" "$revision" "$has_web" "$layout" > "$result_file"
fi
completed=true
printf 'Channel switched to %s. Previous .env backup: %s\n' "$channel" "$backup" >&2
