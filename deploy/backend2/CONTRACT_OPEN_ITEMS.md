# B2 관련 계약 미확정 사항 (CONTRACT 1.3.1 후보)

> **기록용 문서.** CONTRACT 1.3.1에서 대부분 결정됐다(`backend/docs/contract/CHANGES.md` "B2 결정 완료"·"AI 확인 대기"). 각 항목의 "현재 동작"·`[5D 잠정]`은 **결정 전 시점의 기록**이다. 위에 "1.3.1 확정·구현" 표시가 있는 항목(O-02·O-05)은 그 표시가 현재 동작이다. 표시가 없는 항목의 현재 상태는 CHANGES.md를 기준으로 한다. 아직 열린 것은 AI 확인 대기 항목(O-09~O-11 잠정 규칙, O-03 AI 단계 제공 여부, AI의 X-Request-Id 반환 여부)이다.

B2 구현 중 v1.3 계약만으로 정할 수 없어 **잠정 규칙**으로 구현했거나 결정을 미룬 항목이다. B2는 이 값을 임의로 확정하지 않는다. 결정이 나면 아래 "소스 위치"만 바꾸면 되도록 모아 두었다.

- 기준 커밋: main `8a7e9ea`. 단, O-02·O-05·O-06은 Phase 5D(`f049599`, 브랜치 `backend2/final-contract-hardening`) 기준이다. 5D에서 B2가 정한 **잠정 정책**은 `[5D 잠정]`으로 표시했다(상세: [PHASE5D_HARDENING.md](PHASE5D_HARDENING.md)). 경로는 `backend/backend2/` 기준 상대 경로(`simulation/...`, `app/...`).
- "결정 주체"는 결정에 반드시 참여해야 하는 쪽이다. 계약 문서 수정은 계약 담당이 한다.
- 관련 테스트의 `[미확정 포함]`·`[잠정]` 표시는 현재 잠정값을 고정하거나 단언을 피한 테스트다. 결정 후 이 테스트를 확정 규칙으로 바꾼다.

## 요약

| ID | 항목 | 현재 B2 동작 | 결정 주체 |
|---|---|---|---|
| O-01 | P07 QUEUED의 `steps[]`·`current_step` | 모두 PENDING, `current_step=null` | 계약 담당, B1(C2 합의) |
| O-02 | P07 UNSUPPORTED의 `steps`·`error`·`failed_step` | [5D 잠정] error는 AI가 준 422 계열 공개 코드만 저장(없거나 계약 밖이면 null). failed_step은 AI steps의 FAILED 단계만. failed_step 있으면 FAILED 모양, 없으면 모두 SKIPPED | 계약 담당, AI, B1 |
| O-03 | RUNNING인데 `current_step=null` | PREDICT를 RUNNING으로 표시 | 계약 담당, AI |
| O-04 | `poll_after_ms` | 진행 중 2000 고정, 종료 0 | 계약 담당, Frontend |
| O-05 | P08 UNSUPPORTED·FAILED 오류 코드 | 422: 저장된 422 코드 또는 `UNSUPPORTED_FACILITY` / 500: 항상 `SIMULATION_FAILED`. 원인 없는 UNSUPPORTED는 P07 `error=null`인데 P08은 `UNSUPPORTED_FACILITY` | 계약 담당 |
| O-06 | I04 UNSUPPORTED 종료 정책 | [5D 잠정] I04 `UNSUPPORTED` → 즉시 Public `UNSUPPORTED` 종료(소유자·DB 기준 deadline 전만). deadline 후 도착이면 `FAILED AI_TIMEOUT` | 계약 담당, AI, B2 |
| O-07 | I03 재전송 허용 조건 | `i03-resend-allowed=false` 고정. 응답 유실 시 deadline까지 보류 후 FAILED | AI(멱등 구현·시험), B1, B2 |
| O-08 | JSONB 키 순서와 공개 응답 의미, `public_request_hash` 형식 | P08은 PostgreSQL jsonb가 정규화한 키 순서로 응답. 해시는 소문자 hex 64자, DB CHECK 없음 | 계약 담당, B1 |
| O-09 | I03 409의 `error.code` | B1 javadoc 가정 `IDEMPOTENCY_CONFLICT` → B2는 재전송 없이 FAILED | 계약 담당, AI, B1 |
| O-10 | I05 409·422의 `error.code` | 409는 `RESULT_NOT_READY`이면 대기, 그 외는 B1 매핑 결과대로 | 계약 담당, AI, B1 |
| O-11 | `X-Internal-Api-Key` 실패 응답 코드 | OpenAPI 응답 목록에 401/403 없음 | 계약 담당, AI, B1 |
| O-12 | Spring 기본 오류(404 경로·405·415)의 본문과 request_id | `ApiError`가 아닐 수 있음(B1 TODO) | 계약 담당, B1 |
| O-13 | CONTRACT 본문 정정(Flyway 버전 표기) | 실제 파일은 `V2026...` 타임스탬프, 계약 문구는 `V1_xx`/`V2_xx` | 계약 담당 |

## 상세

### O-01 P07 QUEUED의 steps[]·current_step

- 소스: `simulation/.../status/StepsCalculator.java:53`(모두 PENDING, PROVISIONAL), `simulation/.../admission/SimulationAdmissionService.java:253`(P06이 QUEUED·progress 0·current_step null로 저장), `simulation/.../worker/AiStatusMapper.java:54`(AI ACCEPTED/QUEUED → 상태·단계 그대로), `SimulationJobProcessor.java:136`(I03 수락 후 단계 그대로).
- 현재 동작: `{"status":"QUEUED","current_step":null,"steps":[DISPATCH PENDING, PREDICT PENDING, SAVE_RESULT PENDING]}`.
- 확정 필요: QUEUED의 `current_step`이 null인지 DISPATCH인지, I03 수락 후(ai_job_id 있음) DISPATCH를 COMPLETED로 보일지. 예시(examples)에 QUEUED 상태 응답이 없다.
- DB: `deploy/backend2/db-drafts/README.md` 미확정 1. SQL은 제한하지 않음.
- 관련 테스트: `StepsCalculatorTest`(`[잠정] … PROVISIONAL로 표시`, 79행), `SimulationStatusHttpIT`(`[미확정 포함] QUEUED`, 276행, 단계 상태값은 단언 안 함).

### O-02 P07 UNSUPPORTED의 steps·error·failed_step

> **1.3.1 확정·구현(공동 브랜치 `feature/b1-api-error-codes`).** 아래 `[5D 잠정]` 내용은 기록용이다. 현재: 원인은 허용 목록 4개(`UNSUPPORTED_FACILITY`, `OUT_OF_SUPPORTED_RANGE`, `UNSUPPORTED_MOCK_SCENARIO`, `UNSUPPORTED_TARGET_WEEK`, `domain/simulation/UnsupportedCause.java`)만 UNSUPPORTED로 저장한다. 원인이 없거나 목록 밖이면 FAILED + `AI_RESPONSE_INVALID`다. failed_step은 AI가 준 단계, 없으면 PREDICT이고 steps는 FAILED와 같은 모양이다(`worker/AiStatusMapper.java`, `status/StepsCalculator.java`).

- 소스: `StepsCalculator.java:54-56`, `domain/simulation/SimulationState.java:137-145`(UNSUPPORTED error code null 허용, failed_step은 호출자가 준 값만), `worker/AiStatusMapper.java:75-78·96-99`(원인 코드·실패 단계 결정), `app/src/main/resources/db/migration/b2/V202610150137__b2_create_simulation.sql:88`(CHECK가 UNSUPPORTED를 제한하지 않음).
- 현재 동작: failed_step이 있으면 FAILED와 같은 모양(앞 COMPLETED·해당 FAILED·뒤 SKIPPED), 없으면 모두 SKIPPED. `error`는 저장된 값을 그대로, 없으면 null(만들어 내지 않음). `current_step=null`, `poll_after_ms=0`.
- [5D 잠정] worker가 저장하는 값: AI I04 `error.code`가 `ApiErrorCode`의 422 계열(`UNSUPPORTED_FACILITY`, `OUT_OF_SUPPORTED_RANGE`, `UNCONFIRMED_ATTRIBUTES`, `INVALID_SCENARIO`, `UNSUPPORTED_MOCK_SCENARIO`)이면 그 코드, 그 외(없음, 계약 6장 Core 결과 범위 항목의 `UNSUPPORTED_TARGET_WEEK`처럼 `ApiErrorCode`에 없는 코드, 5xx 코드)는 `error=null`(AI 코드는 WARN 로그에만). failed_step은 AI steps에 FAILED가 있을 때만.
- 알려진 차이: failed_step 없는 UNSUPPORTED는 I03가 끝났어도 DISPATCH까지 SKIPPED로 보인다(OpenAPI 위반은 아님, 표시 문제).
- 확정 필요: UNSUPPORTED에서 `error` 필수 여부와 코드(예: `UNSUPPORTED_TARGET_WEEK`, `UNSUPPORTED_MOCK_SCENARIO`), 단계 상태(FAILED인지 SKIPPED인지), failed_step 필수 여부.
- DB: 미확정 2·3.
- 관련 테스트: `SimulationStatusHttpIT`(`[미확정 포함] UNSUPPORTED`, 293행), `StepsCalculatorTest` 79행, `AiStatusMapperTest.unsupportedCauseAndStep`, `SimulationWorkerUnsupportedIT`.

### O-03 RUNNING인데 current_step이 null

- 소스: `StepsCalculator.java:47-49`, `AiStatusMapper.java:56-60`(AI RUNNING의 steps에 RUNNING 단계가 없으면 현재 값 유지 → QUEUED에서 넘어오면 null).
- 현재 동작: PREDICT를 RUNNING으로 표시(DISPATCH COMPLETED, SAVE_RESULT PENDING). 근거: SAVE_RESULT는 AI 완료 후에만 쓰므로 AI RUNNING이면 예측 중.
- 확정 필요: AI I04가 RUNNING일 때 RUNNING 단계를 항상 주는지(AI), 안 주면 Public에서 어떻게 보일지(계약).
- 관련 테스트: `StepsCalculatorTest` 79행.

### O-04 poll_after_ms

- 소스: `simulation/.../status/PollAfterPolicy.java`(종료 0, 진행 중 설정값), `app/src/main/resources/application.yml` `whatif.simulation.poll-after-ms: 2000`(P06 202와 P07 공통).
- 현재 동작: QUEUED·RUNNING 2000ms 고정, 종료 상태 0. 동적 계산·DB 저장 없음.
- 확정 필요: 진행 중 값을 고정할지 단계·경과 시간별로 바꿀지, 저장할지(DB 미확정 6), Frontend가 하한·상한을 둘지. 계약은 202에서 최소 500만 정한다(`SimulationAccepted.poll_after_ms minimum 500`).
- 관련 테스트: `StepsCalculatorTest`(`poll_after_ms: 종료 상태 0 …`, 99행), `SimulationStatusHttpIT` 212·222행.

### O-05 P08 UNSUPPORTED·FAILED 오류 코드

> **1.3.1 확정·구현(공동 브랜치 `feature/b1-api-error-codes`).** 아래 내용은 기록용이다. 현재: UNSUPPORTED 422의 `error.code` = 저장된 `status.error.code`(허용 목록 안, 기본값 없음). 원인 없이(1.3.1 이전) 또는 목록 밖 원인으로 저장된 UNSUPPORTED 행은 DB를 바꾸지 않고 조회 때 P07 FAILED + `AI_RESPONSE_INVALID`(failed_step은 저장값과 관계없이 PREDICT), P08 500 `SIMULATION_FAILED`로 보인다(`status/SimulationStatusQueryService.java`, `result/SimulationResultQueryService.java`).

- 소스: `simulation/.../result/SimulationResultQueryService.java` `find`·`unsupportedCode`.
- 현재 동작: UNSUPPORTED → 422, 저장된 원인 코드가 422 계열 공개 코드면 그 코드, 아니면 `UNSUPPORTED_FACILITY`(examples/20 형식). FAILED → 500 `SIMULATION_FAILED`(원인은 P07 `status.error`에만).
- 확정 필요: CONTRACT 5장은 "UNSUPPORTED=422, FAILED=500"만 정하고 `error.code`를 정하지 않는다. 기본값 `UNSUPPORTED_FACILITY`가 맞는지(시설이 아니라 주차·기간 문제일 수 있음), FAILED에서 원인 코드를 노출할지.
- 관련 테스트: `SimulationResultHttpIT`(`UNSUPPORTED → 422 …`, 309행).

### O-06 I04 UNSUPPORTED 종료 정책

- 5C-2(main `8a7e9ea`) 동작: 상태를 바꾸지 않고 계속 조회 → deadline(180초) 뒤 `FAILED + AI_TIMEOUT`. worker가 Public UNSUPPORTED를 만드는 경로가 없었다.
- [5D 잠정] 현재 동작: I04가 `status=UNSUPPORTED`를 주면 즉시 Public `UNSUPPORTED`로 종료한다. `dispatch_state=DONE`, lease 해제, `current_step=null`, progress·`ai_job_id` 보존, 결과 행 없음, 이후 polling 없음. 소유자(version·lease)이고 DB 시계로 deadline 전일 때만 바꾸고, deadline이 지났으면 `FAILED + AI_TIMEOUT`. 연결 오류·timeout·5xx(`AiClientException`)는 UNSUPPORTED로 보지 않는다. 원인·단계는 O-02, P08 코드는 O-05.
- 소스: `worker/AiStatusMapper.java:75-78`, `worker/SimulationJobProcessor.java:218·392`(`unsupported()`), `persistence/jdbc/JdbcSimulationRepository.java:178`(`FINISH_UNSUPPORTED`), `worker/JobOutcome.java:22`.
- 확정 필요: 위 잠정 정책 승인 여부, UNSUPPORTED `error` 필수 여부와 허용 코드(`UNSUPPORTED_TARGET_WEEK`를 `ApiErrorCode`에 넣을지), AI가 어떤 경우에 I03 뒤 UNSUPPORTED를 내는지(I02에서 이미 걸러지는지).
- 관련 테스트: `AiStatusMapperTest.unsupportedAndInvalid`·`unsupportedCauseAndStep`, `SimulationWorkerIT.unsupportedTerminates`(5D에서 기대값을 "polling 계속" → "UNSUPPORTED 종료"로 변경), `SimulationWorkerUnsupportedIT` 8건.

### O-07 I03 재전송 허용 조건

- 소스: `application.yml` `whatif.worker.i03-resend-allowed: false`, `worker/WorkerSettings.java:15`, `SimulationJobProcessor.java:94-101`(첫 송신이 아니면 재전송 금지 → deadline까지 보류), `SimulationJobProcessor.java:155-162`(`dispatchFailed`: 재전송 금지면 원인 코드로 FAILED).
- 현재 동작: I03는 "첫 claim(version 1, attempts 0)"에서만 보낸다. I03 timeout·응답 유실·앱 kill 후에는 다시 보내지 않고 deadline 뒤 `FAILED AI_TIMEOUT`.
- 확정 필요(계약 4장 I03 멱등 항목 "보장이 구현되고 시험된 후"의 구체 기준): AI 멱등 구현(`AI_ACCEPTANCE_TESTS.md` AT-I03-1~9), 409 코드(O-09), B1 클라이언트가 I03를 자동 재시도하지 않을 것, 재전송 간격·횟수 상한(현재 2/4/8/10초, deadline 상한).
- 관련 테스트: `SimulationWorkerIT`(`I03 timeout, 재전송 미허용(기본) …` 304행, `… 재전송 허용(멱등 확인 후) …` 320행), `compose-e2e.ps1` R-E, `compose-multi-e2e.ps1` S.

### O-08 JSONB 키 순서와 공개 응답 의미, public_request_hash 형식

- 소스: `simulation/.../persistence/package-info.java:7`(jsonb는 의미만 보존, 키 순서·공백 정규화), `SimulationResultQueryService.java`(P08은 `public_result_jsonb`를 읽어 그대로 응답), `SimulationAdmissionService.java:165`(P06 재전송 응답은 레코드로 다시 직렬화해 키 순서 고정), `persistence/SimulationRow.java:20`(해시 형식 미확정이라 그대로 저장), B1 `Sha256CanonicalHasher.sha256Hex`(소문자 hex 64자).
- 현재 동작: P08 응답의 객체 키 순서는 AI·조합 순서가 아니라 PostgreSQL jsonb 순서(짧은 키 먼저)다. 값·배열 순서·숫자 표기는 보존한다. `public_request_hash`에는 DB 형식 CHECK가 없다.
- 확정 필요: (1) 공개 응답의 객체 키 순서는 의미가 없다고 계약에 명시할지(B2 의견: 명시 필요. Frontend·검사기가 키 순서에 의존하지 않게). (2) 바이트 단위 동일 응답이 필요한 곳이 있는지(있으면 text 컬럼 필요). (3) 해시 표기(소문자 hex 64자)를 계약·DB CHECK로 고정할지(DB 미확정 4).
- 관련 테스트: `SimulationResultHttpIT` 210·238행(키 순서 무관·배열 순서·숫자 표기 보존), `JdbcSimulationRepositoryIT` 91행, `SimulationAdmissionHttpIT` 337행(키·요일 순서가 달라도 같은 요청).

### O-09 I03 409의 error.code

- 소스: B1 `backend/backend1/ai-client/src/main/java/com/whatif/aiclient/api/AiClientException.java` javadoc("I03 같은 simulation_id 다른 payload → IDEMPOTENCY_CONFLICT(409)"), `SimulationJobProcessor.java:157`(이 코드면 재전송 없이 FAILED).
- 확정 필요: AI가 409에 어떤 `error.code`를 넣는지. 계약은 "다르면 409"만 쓴다.
- 관련 테스트: 없음(HTTP 클라이언트 없음). `AI_ACCEPTANCE_TESTS.md` AT-I03-4·AT-B-9.

### O-10 I05 409·422의 error.code

- 소스: `SimulationJobProcessor.java` `fetchAndSaveResult`(`RESULT_NOT_READY` 코드나 aiCode면 다시 대기, `AI_JOB_NOT_FOUND`면 FAILED, retryable이면 재시도, 그 외 FAILED).
- 확정 필요: OpenAPI는 I05에 409·422를 두지만 코드와 의미(완료 전·UNSUPPORTED Job)를 정하지 않았다. I04의 없는 Job 코드 `AI_JOB_NOT_FOUND`도 `ApiErrorCode`에 없는 AI 코드다.
- 관련 테스트: 없음(HTTP 클라이언트 없음). AT-I05-2~4.

### O-11 X-Internal-Api-Key 실패 응답

- OpenAPI: I01~I05·H01에 `InternalKey` 보안이 있지만 401/403 응답이 없다. B1 클라이언트가 이를 `AI_UNAVAILABLE`로 볼지(설정 오류) 결정 필요. 키 값의 주입 방식(환경변수 이름)도 B1·AI가 맞춘다.

### O-12 Spring 기본 오류의 본문과 request_id

- 소스: B1 `backend/backend1/wiring/src/main/java/com/whatif/wiring/web/ApiExceptionHandler.java:55-56`(Spring 기본 응답을 그대로 둠, TODO(CONTRACT 1.3.1)). 응답 헤더 `X-Request-Id`는 `RequestIdFilter`가 항상 넣는다.
- 확정 필요: 없는 경로 404·405·406·415에도 `ApiError` 본문(request_id 포함)을 줄지. CONTRACT 8장 "error.request_id는 null로 응답하지 않는다"와의 관계.

### O-13 CONTRACT 본문 정정

- CONTRACT 4장 "Flyway 버전은 B1 = V1_xx, B2 = V2_xx"와 실제 파일(`V202610150136__…` 등 타임스탬프 버전, 폴더 `db/migration/b1`·`b2`)이 다르다. 8장 컬럼 목록과 실제 B2 테이블(C1~C5 합의 반영)도 정정 대상이다(DB 미확정 5).
