#!/usr/bin/env bash
set -euo pipefail
here="$(cd -- "$(dirname -- "$0")" && pwd)"
private="${1:?private directory required}"
# Compose lets shell variables override --env-file values; a leftover one could address another instance's project.
for v in DEMO_BACKEND_IMAGE DEMO_OPENAI_SECRET_FILE DEMO_OPENAI_MODEL DEMO_INSTANCE_ID DEMO_PRIVATE_DIR DEMO_ARTIFACT_DIR DEMO_HTTP_PORT; do
  if [[ -n "${!v:-}" ]]; then echo "Unset $v in this shell first; the instance files define it." >&2; exit 1; fi
done
args=(--env-file "$private/compose.env" -f "$here/compose.yml")
services=(backend ai gateway)
# An instance started with the OpenAI overlay also owns openai-bridge/openai-egress; manage them together.
if [[ -f "$private/openai.env" ]]; then args+=(--env-file "$private/openai.env" -f "$here/compose.openai.yml"); services+=(openai-bridge openai-egress); fi
if [[ "${3:-local}" == aws ]]; then args+=(-f "$here/compose.aws.yml" --profile aws); fi
case "${2:-status}" in
 status) docker compose "${args[@]}" ps ;;
 logs) docker compose "${args[@]}" logs --tail 100 "${services[@]}" ;;
 restart-backend) docker compose "${args[@]}" restart backend ;;
 stop) docker compose "${args[@]}" down --timeout 30 --remove-orphans ;; # Volumes deliberately retained; orphans = this project only.
 *) echo 'Unknown operation' >&2; exit 1 ;;
esac
