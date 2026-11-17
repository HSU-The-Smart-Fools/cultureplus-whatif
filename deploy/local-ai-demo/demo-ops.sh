#!/usr/bin/env bash
set -euo pipefail
here="$(cd -- "$(dirname -- "$0")" && pwd)"
private="${1:?private directory required}"
args=(--env-file "$private/compose.env" -f "$here/compose.yml")
if [[ "${3:-local}" == aws ]]; then args+=(-f "$here/compose.aws.yml" --profile aws); fi
case "${2:-status}" in
 status) docker compose "${args[@]}" ps ;;
 logs) docker compose "${args[@]}" logs --tail 100 backend ai gateway ;;
 restart-backend) docker compose "${args[@]}" restart backend ;;
 stop) docker compose "${args[@]}" down --timeout 30 ;; # Volumes deliberately retained.
 *) echo 'Unknown operation' >&2; exit 1 ;;
esac
