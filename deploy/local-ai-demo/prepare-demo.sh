#!/usr/bin/env bash
set -euo pipefail
here="$(cd -- "$(dirname -- "$0")" && pwd)"
artifacts="$(realpath "${1:?artifact directory required}")"
expected="$(realpath "${2:?verified inventory required}")"
private="$(realpath -m "${3:?new private directory required}")"
repo="$(realpath "$here/../..")"
[[ "$private/" != "$repo/"* ]] || { echo 'Private directory must be outside Git' >&2; exit 1; }
[[ ! -e "$private" ]] || { echo 'Existing instance preserved; use a new directory' >&2; exit 1; }
mkdir -m 700 "$private"
docker build -t cultureplus-demo-ai:3.2 "$here/images/ai"
docker build -t cultureplus-demo-edge:local "$here/images/edge"
docker run --rm --network none --read-only --user "$(id -u):$(id -g)" --cap-drop ALL --security-opt no-new-privileges \
 --mount "type=bind,source=$artifacts,target=/ai,readonly" \
 --mount "type=bind,source=$expected,target=/evidence/inventory.json,readonly" \
 --mount "type=bind,source=$here/prepare.py,target=/prepare.py,readonly" \
 --mount "type=bind,source=$private,target=/private" cultureplus-demo-ai:3.2 python /prepare.py
id="$(docker run --rm --network none --mount "type=bind,source=$private/instance.json,target=/instance.json,readonly" cultureplus-demo-ai:3.2 python -c 'import json; print(json.load(open("/instance.json"))["id"])')"
docker run --rm -i --network none --user "$(id -u):$(id -g)" --mount "type=bind,source=$private,target=/secrets" cultureplus-demo-edge:local htpasswd -B -C 10 -i -c /secrets/htpasswd demo < "$private/http_password"
chmod 600 "$private/http_password"; chmod 644 "$private/htpasswd"
printf 'DEMO_INSTANCE_ID=%s\nDEMO_ARTIFACT_DIR=%s\nDEMO_PRIVATE_DIR=%s\nDEMO_HTTP_PORT=%s\n' "$id" "$artifacts" "$private" "${DEMO_HTTP_PORT:-18080}" > "$private/compose.env"
echo 'Prepared local files only. No cloud transfer performed.'
