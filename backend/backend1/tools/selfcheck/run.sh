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
# 순수 Java 원칙: JDK + jackson-annotations만으로 컴파일되는 파일만 본다. 아래는 JUnit(./gradlew :ai-client:test)에서 본다.
#  - web/(Spring MVC), aiclient/http/(Jackson databind·HttpClient)
#  - #21: aiclient/model/{PythonAiExtensions,PythonAiInsights,PythonSyncCompatibility}(Jackson databind),
#         stub/OfficialPredictionValidator(Jackson databind·http) → 이를 쓰는 stub/EnvelopeAiResultValidator
#         (examples/17·25·26 검사는 AiClientSelfCheckTest가 같은 항목으로 본다)
#  - #23: aiclient/model/DecisionCardProjection(Jackson databind)
find "$ROOT/common" "$ROOT/facility" "$ROOT/scenario" "$ROOT/ai-client" -name '*.java' -path '*src/main*' \
  ! -path '*/web/*' ! -path '*/aiclient/http/*' \
  ! -path '*/aiclient/model/PythonAiExtensions.java' ! -path '*/aiclient/model/PythonAiInsights.java' \
  ! -path '*/aiclient/model/PythonSyncCompatibility.java' ! -path '*/aiclient/model/DecisionCardProjection.java' \
  ! -path '*/aiclient/stub/OfficialPredictionValidator.java' ! -path '*/aiclient/stub/EnvelopeAiResultValidator.java' \
  > "$OUT/files.txt"
# 제외 목록이 낡으면 바로 알 수 있게: 남은 파일이 순수 Java가 아니면 멈춘다.
if grep -lE '(tools|com\.fasterxml)\.jackson\.databind|java\.net\.http\.|org\.springframework\.' $(cat "$OUT/files.txt"); then
  echo "위 파일이 순수 Java가 아니다. run.sh 제외 목록에 넣고 JUnit으로 본다." >&2; exit 1; fi
JA="$(find "${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2" -name 'jackson-annotations-*.jar' ! -name '*-sources.jar' 2>/dev/null | sort -V | tail -1)"
if [ -z "$JA" ]; then echo "jackson-annotations jar를 찾지 못했다. backend/에서 ./gradlew build를 한 번 실행한다." >&2; exit 1; fi
javac -encoding UTF-8 --release 21 -nowarn -cp "$JA" -d "$OUT" @"$OUT/files.txt" "$HERE/SelfCheck.java"
EX="$HERE/fixtures" java -cp "$OUT:$JA" SelfCheck
