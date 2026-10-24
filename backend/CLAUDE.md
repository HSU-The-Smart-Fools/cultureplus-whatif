# whatif-backend 작업 규칙

나는 Backend1(B1)이다. 내가 수정하는 곳은 backend1/ 아래뿐이다
(common, facility, scenario, ai-client, wiring, tools/selfcheck).
공유 파일(settings.gradle, build.gradle, compose.local.yml, docs/, 루트 .github/CODEOWNERS)은 PR로만 바꾸고 B2 리뷰를 받는다.

## 기준 문서 (충돌 시 위가 이긴다)
1. docs/contract/openapi_v1.3.yaml
2. docs/contract/CONTRACT.md, docs/contract/examples/
3. docs/plan.md (주차별 순서·끝 기준)
4. docs/design-v1.3.pdf (배경 참고용)

## 지킬 것
- backend/backend2/와 루트 deploy/backend2/는 읽기만 허용한다(통합 점검, 인터페이스 사용처 확인, 리뷰 목적). 생성·수정·삭제는 금지한다. B2 테스트는 일회용 DB에서만 실행한다. plan.md의 B2 항목은 여전히 실행하지 않고, 필요한 것은 'B2 요청 목록'으로만 적는다.
- 과거 관측 자료(학습·Historical Profile·coverage·Analog)의 범위는 2025-01-01~2025-12-31뿐이다. 2024 이전·2026 자료를 가정하거나 만들지 않는다.
  이 제한은 기획 프로그램의 start_date/end_date(미래 날짜)에는 적용하지 않는다.
  실제 수령·검수 여부는 AI/Data 확인 사항이므로 MOCK에서는 coverage를 null + reason_code로 둔다(CONTRACT 120행, examples/03).
- B2가 쓰는 인터페이스 5개의 시그니처를 바꾸지 않는다. 바꿔야 하면 먼저 묻는다.
- 계약과 코드가 다르면 코드를 계약에 맞춘다. 계약이 틀린 것 같으면 수정하지 말고 보고한다.
- B1 Flyway SQL은 backend1/wiring/src/main/resources/db/migration/b1/에 `V{yyyyMMddHHmm}__b1_{설명}.sql`로 둔다(README 4장).
  새 파일 버전은 main의 모든 마이그레이션보다 커야 한다. 머지 직전 main을 받아 더 작으면 현재 시각으로 rename한다.
  공유 DB에 적용된 파일은 고치지 않고 새 파일을 추가한다.
- 비밀번호·API 키를 코드, yml, 커밋에 쓰지 않는다. 환경변수만 쓴다.
- 실행하지 않은 테스트를 통과했다고 쓰지 않는다. ACCEPTANCE는 실제 실행한 것만 바꾼다.
- 데이터·모델 사실(특징 목록, 검증 기준값 등)을 추측해 넣지 않는다. 미정이면 TODO(AI/Data)로 남긴다.

## 작업 방식
- 코드 전에 계획(바꿀 파일, 확인 방법)을 먼저 보여준다.
- 끝나면 `./gradlew build`와 관련 테스트를 실제로 돌리고 결과를 그대로 보고한다.
- 응답 JSON은 examples의 해당 파일과 비교해 차이를 보고한다.
- macOS 기본 python3(3.9)는 requirements 설치가 실패한다. Python 3.10 이상 venv를 쓴다.
- 계약 검사: `cd docs/contract && python3.13 -m venv .venv && .venv/bin/pip install -r requirements.txt && .venv/bin/python tests/check_contract.py`
- 셀프체크: `bash backend1/tools/selfcheck/run.sh`
- Mac 환경이다: `./gradlew`. `:app:bootRun`이 가능하다(B2 app 있음). 통합 확인은 일회용 DB(포트 55432)로 한다(README 2장).
  확인이 끝나면 앱을 내리고 `docker stop whatif-int-test`로 DB를 지운다.
