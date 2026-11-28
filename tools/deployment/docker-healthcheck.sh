#!/bin/sh
set -eu

role=$(cat /tmp/componentvault-role)
case "$role" in
    all)
        exec python -c 'import sys, urllib.request; [urllib.request.urlopen(url, timeout=3).close() for url in ("http://127.0.0.1:8787/health", "http://127.0.0.1:80/")]'
        ;;
    api) url=http://127.0.0.1:8787/health ;;
    web) url=http://127.0.0.1/ ;;
    updater) url=http://127.0.0.1:8790/health ;;
    *) exit 1 ;;
esac

exec python -c 'import sys, urllib.request; urllib.request.urlopen(sys.argv[1], timeout=3).close()' "$url"
