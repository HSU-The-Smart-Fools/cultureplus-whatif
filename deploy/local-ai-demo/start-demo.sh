#!/usr/bin/env bash
set -euo pipefail
here="$(cd -- "$(dirname -- "$0")" && pwd)"
private="${1:?private directory required}"
mode="${2:-local}"
args=(--env-file "$private/compose.env" -f "$here/compose.yml")
if [[ "$mode" == aws ]]; then
  [[ "${DEMO_AWS_TRANSFER_AUTHORIZATION_CONFIRMED:-}" == YES ]] || { echo 'Written transfer permission must be reviewed first' >&2; exit 1; }
  [[ -s "$private/aws-authorization-reference.txt" ]] || { echo 'Authorization evidence reference missing' >&2; exit 1; }
  [[ -n "${DEMO_DOMAIN:-}" ]] || { echo 'Owned DNS domain required' >&2; exit 1; }
  args+=(-f "$here/compose.aws.yml" --profile aws)
elif [[ "$mode" != local ]]; then
  echo 'Unknown deployment mode' >&2; exit 1
fi
# This script starts LOCAL FILES ONLY. It has no upload/scp/registry push action.
if [[ "$mode" == aws ]]; then
  docker compose "${args[@]}" up -d --no-build --pull never --wait --wait-timeout 180
else
  docker compose "${args[@]}" up -d --build --wait --wait-timeout 180
fi
