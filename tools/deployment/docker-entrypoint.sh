#!/bin/sh
set -eu

usage() {
    cat <<'EOF'
Usage: componentvault-entrypoint [all|api|web|updater] [arguments...]

Default mode starts both the API (port 8787) and Web console (port 80)
in one container. The Compose deployment publishes both ports from one service.
  all       API + Web together (default)
  api       API only; retained for compatibility and diagnostics
  web       Web only; retained for compatibility and diagnostics
  updater   Optional Compose update worker on port 8790

Additional arguments are passed to the selected service when supported.
EOF
}

role=${1:-all}
case "$role" in
    all|app|combined)
        [ "$#" -eq 0 ] || shift
        [ "$#" -eq 0 ] || { echo "The combined mode does not accept service arguments." >&2; exit 2; }
        role=all
        set -- python /usr/local/bin/componentvault-supervisor
        ;;
    api)
        if [ "$#" -gt 0 ]; then shift; fi
        set -- uvicorn app.main:app --host 0.0.0.0 --port 8787 "$@"
        ;;
    uvicorn|/usr/local/bin/uvicorn)
        role=api
        ;;
    web)
        shift
        set -- nginx -g 'daemon off;' "$@"
        ;;
    nginx|/usr/sbin/nginx)
        role=web
        ;;
    updater)
        shift
        set -- uvicorn app:app --app-dir /app/updater --host 0.0.0.0 --port 8790 --workers 1 "$@"
        ;;
    -h|--help|help)
        usage
        exit 0
        ;;
    *)
        echo "Unknown container role: $role (expected all, api, web, or updater; see --help)" >&2
        exit 1
        ;;
esac

printf '%s\n' "$role" > /tmp/componentvault-role
exec "$@"
