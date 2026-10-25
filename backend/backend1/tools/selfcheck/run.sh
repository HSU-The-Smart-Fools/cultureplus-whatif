#!/usr/bin/env bash
# Gradle/Spring 없이 순수 Java 모듈(common, facility, scenario, ai-client)과 인터페이스 stub을 점검한다.
# 필요: JDK 21, python3, jackson-annotations jar(어노테이션만. ./gradlew build 한 번이면 Gradle 캐시에 생긴다).
# 사용: bash tools/selfcheck/run.sh
set -euo pipefail
# ROOT = backend/backend1
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"; HERE="$ROOT/tools/selfcheck"; OUT="$(mktemp -d)"
python3 - "$HERE/fixtures" <<'PY'
import json,hashlib,sys,pathlib
d=pathlib.Path(sys.argv[1]); o=json.loads((d/'06_simulation_request.json').read_text(encoding='utf-8'))
c=json.dumps(o,sort_keys=True,separators=(',',':'),ensure_ascii=False)
(d/'py_canon.txt').write_text(c,encoding='utf-8'); (d/'py_sha.txt').write_text(hashlib.sha256(c.encode()).hexdigest())
PY
find "$ROOT/common" "$ROOT/facility" "$ROOT/scenario" "$ROOT/ai-client" -name '*.java' -path '*src/main*' ! -path '*/web/*' ! -path '*/aiclient/http/*' ! -path '*/facility/jdbc/*' > "$OUT/files.txt"   # web(Spring MVC)·aiclient/http(Jackson·HttpClient)·facility/jdbc(Spring JDBC)는 JUnit에서 본다
JA="$(find "${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2" -name 'jackson-annotations-*.jar' ! -name '*-sources.jar' 2>/dev/null | sort -V | tail -1)"
if [ -z "$JA" ]; then echo "jackson-annotations jar를 찾지 못했다. backend/에서 ./gradlew build를 한 번 실행한다." >&2; exit 1; fi
javac -encoding UTF-8 --release 21 -nowarn -cp "$JA" -d "$OUT" @"$OUT/files.txt" "$HERE/SelfCheck.java"
EX="$HERE/fixtures" java -cp "$OUT:$JA" SelfCheck
