# whatif-backend 작업 규칙

나는 Backend1(B1)이다. 내가 수정하는 곳은 backend1/ 아래뿐이다
(common, facility, scenario, ai-client, wiring, tools/selfcheck).
공유 파일(settings.gradle, build.gradle, compose.local.yml, docs/)은 PR로만 바꾸고 B2 리뷰를 받는다.

## 기준 문서 (충돌 시 위가 이긴다)
1. docs/contract/openapi_v1.3.yaml
2. docs/contract/CONTRACT.md, docs/contract/examples/
3. docs/plan.md (주차별 순서·끝 기준)
4. docs/design-v1.3.pdf (배경 참고용)

## 지킬 것
- backend2/ 아래와 B2 브랜치는 읽기만 한다. 만들지도 고치지도 않는다. 필요하면 변경 제안만 적는다.
- B2가 쓰는 인터페이스 5개의 시그니처를 바꾸지 않는다. 바꿔야 하면 먼저 묻는다.
- 계약과 코드가 다르면 코드를 계약에 맞춘다. 계약이 틀린 것 같으면 수정하지 말고 보고한다.
- B1 Flyway SQL은 backend1/wiring/src/main/resources/db/migration/b1/에 V1_xxx로 둔다. 적용된 파일은 고치지 않고 새 파일을 추가한다.
- 비밀번호·API 키를 코드, yml, 커밋에 쓰지 않는다. 환경변수만 쓴다.
- 실행하지 않은 테스트를 통과했다고 쓰지 않는다. ACCEPTANCE는 실제 실행한 것만 바꾼다.
- 데이터·모델 사실(특징 목록, 검증 기준값 등)을 추측해 넣지 않는다. 미정이면 TODO(AI/Data)로 남긴다.

## 작업 방식
- 코드 전에 계획(바꿀 파일, 확인 방법)을 먼저 보여준다.
- 끝나면 `./gradlew build`와 관련 테스트를 실제로 돌리고 결과를 그대로 보고한다.
- 응답 JSON은 examples의 해당 파일과 비교해 차이를 보고한다.
- 계약 검사: `cd docs/contract && pip install -r requirements.txt && python tests/check_contract.py`
- 셀프체크: `bash backend1/tools/selfcheck/run.sh`
- Mac 환경이다: `./gradlew`. `:app:bootRun`은 B2가 backend2/app을 만든 뒤부터 가능하다. 그 전에는 JUnit과 셀프체크로 확인한다.
