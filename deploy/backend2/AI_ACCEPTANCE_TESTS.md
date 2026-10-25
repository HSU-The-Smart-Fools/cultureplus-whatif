# 실제 AI 연동 수용 테스트 (I01~I05, H01)

B1 `HttpInternalAiClient`와 AI v1.3 서버가 준비된 뒤 실행할 시험 기준이다. **2026-10-23 기준 모두 미실행(NOT_RUN)**이다. main에는 HTTP AI 클라이언트와 v1.3 AI 서버가 없어서 실행할 수 없다(`INTEGRATION_BLOCKERS.md`).

- 기준: `openapi_v1.3.json`(Internal 5개 + Health), `CONTRACT.md` 4~6A장, `ACCEPTANCE.md`(E01~E28), `examples/12~18·26`.
- 기존 B2 E2E(`compose-e2e.ps1`, `compose-multi-e2e.ps1`)는 B1 Fixture로 돌며 이 문서의 시험을 대신하지 않는다. 그 스크립트의 의미는 바꾸지 않고, 실제 AI 시험은 별도로 기록한다.
- 기록 항목(ACCEPTANCE와 같음): 날짜, Spring commit, AI commit, contract version, data_mode, simulation_id, ai_job_id, 담당자, 로그 위치, 결과(PASS/FAIL/NOT_RUN).

## 0. 시작 조건

| # | 조건 | 담당 | 확인 방법 |
|---|---|---|---|
| S1 | AI 서버가 6개 경로(H01, I01~I05)를 OpenAPI v1.3대로 제공 | AI | 아래 A 단계 직접 호출 |
| S2 | AI `ai_job` 영속 저장(simulation_id UNIQUE, request_hash, 상태, 결과) | AI | 재시작 시험 |
| S3 | AI 실행 이미지(Dockerfile)와 포트·환경변수 문서 | AI | `docker run` 후 H01 |
| S4 | B1 `HttpInternalAiClient`(I01~I05·H01), 오류 → `AiClientException` 매핑 | B1 | B1 단위 시험 + 아래 B 단계 |
| S5 | `X-Internal-Api-Key` 송수신, `X-Request-Id` 전파 | B1·AI | AI 접근 로그 |
| S6 | compose에 AI 서비스 추가(내부망만, 포트 비공개), Spring의 AI 주소 설정 | B2 | 단, S1~S4 이후에 추가 |
| S7 | B1 Fixture의 MOCK 범위 판정, `AiResultValidator` 규칙 완성 | B1 | B2 SKIP 2건이 통과로 바뀜 |

S1~S5가 안 되면 B 단계를 시작하지 않는다. 시험 중에는 `whatif.worker.i03-resend-allowed=false`(기본값)를 유지한다. 바꾸는 조건은 4장이다.

## 1. A 단계: AI 서버 단독 (HTTP 직접 호출)

AI 서버를 단독으로 띄우고 curl 등으로 부른다. 응답은 OpenAPI 스키마 검사기(`backend/docs/contract/tests/check_contract.py`가 쓰는 것과 같은 스키마)로 확인한다. 모든 요청에 `X-Internal-Api-Key`, `X-Request-Id`를 넣는다.

### H01 `GET /internal/health`

| ID | 동작 | 기대 결과 |
|---|---|---|
| AT-H01-1 | 정상 호출 | 200, `examples/18` 형태(`status=READY`, `service=cultureplus-ai`, `data_mode`, `model_version`) |
| AT-H01-2 | 모델·데이터를 못 읽는 상태로 기동 | 503 `ApiError`(또는 계약에 맞는 `NOT_READY`), 수치 응답 없음 |
| AT-H01-3 | `X-Internal-Api-Key` 없음·틀림 | 거절(상태 코드는 계약 확인 필요 — `CONTRACT_OPEN_ITEMS.md` O-11) |

### I01 `POST /internal/ai/v1/plans/structure`

| ID | 동작 | 기대 결과 |
|---|---|---|
| AT-I01-1 | `examples/04` | 200, `AIAttributeCandidates`(`dictionary_version`, `attributes`, `data_mode`). `examples/05`처럼 후보가 1개 이상 나오는지(빈 배열만 내면 기능 미구현으로 기록) |
| AT-I01-2 | 후보 검사 | 각 후보 `status=SUGGESTED`, `source_field` ∈ {program_name, description}, `evidence_text`가 그 필드 원문에 실제로 있음, 최대 20개, `attr_id` 중복 없음 |
| AT-I01-3 | 스키마 위반 요청(필수 누락, 미등록 키) | 400 `ApiError` |
| AT-I01-4 | 같은 입력 2회 | 같은 후보 집합(사전 버전이 같을 때). 다르면 이유 기록 |

### I02 `POST /internal/ai/v1/simulations/validate`

| ID | 동작 | 기대 결과 |
|---|---|---|
| AT-I02-1 | `examples/12` | 200 = `examples/13`의 구조. `predictable=true`, `data_snapshot_id`, `model_version`, `fallback_model_versions`(배열, 빈 배열 가능) 필수 |
| AT-I02-2 | MOCK에서 고정 조건 밖(예: 12월 기간) | 200 `predictable=false` + issues `UNSUPPORTED_MOCK_SCENARIO` |
| AT-I02-3 | MOCK에서 `closed_dates` 비어 있지 않음(`examples/27` 형태) | 위와 같음 |
| AT-I02-4 | 지원하지 않는 시설 | `facility_supported=false` |
| AT-I02-5 | 400 요청 | 400 `ApiError`, `request_id`가 보낸 `X-Request-Id`와 같음 |

### I03 `POST /internal/ai/v1/simulation-jobs` — 2장에서 자세히

### I04 `GET /internal/ai/v1/simulation-jobs/{ai_job_id}/status`

| ID | 동작 | 기대 결과 |
|---|---|---|
| AT-I04-1 | I03 직후 | 200, `status` ∈ ACCEPTED/QUEUED/RUNNING, `progress` 0~100, `steps`는 DISPATCH/PREDICT/SAVE_RESULT 코드만 |
| AT-I04-2 | 완료까지 반복 | 최종 COMPLETED 또는 FALLBACK(`examples/16`). 진행률이 줄지 않음 |
| AT-I04-3 | 없는 `ai_job_id` | 404 `ApiError`, `error.code=AI_JOB_NOT_FOUND`(B2가 이 코드로 FAILED 처리, `SimulationJobProcessor.AI_JOB_NOT_FOUND`) |
| AT-I04-4 | 실패 Job | `status=FAILED`, `error`에 계약 코드(`ApiErrorCode` 이름과 정확히 같아야 B2가 그대로 공개. 아니면 `SIMULATION_FAILED`) |
| AT-I04-5 | 예측 불가 Job | 200 `status=UNSUPPORTED`(예외·5xx가 아니라 **응답**). `error.code`는 422 계열 공개 코드(`UNSUPPORTED_FACILITY`, `OUT_OF_SUPPORTED_RANGE`, `UNCONFIRMED_ATTRIBUTES`, `INVALID_SCENARIO`, `UNSUPPORTED_MOCK_SCENARIO`) 중 하나, 지원 불가가 정해진 단계는 `steps`에 `FAILED`. 최종 판정일 때만 보낸다(일시 장애에 쓰지 않음). 어떤 입력에서 I03 뒤 UNSUPPORTED가 나는지 AI가 명시 |

### I05 `GET /internal/ai/v1/simulation-jobs/{ai_job_id}/result`

| ID | 동작 | 기대 결과 |
|---|---|---|
| AT-I05-1 | COMPLETED 후 | 200 = `examples/17` 구조. `ai_job_id`·`simulation_id`·`data_mode`·`forecast_origin`·`data_snapshot_id`·`model_version`이 I03 요청과 같음 |
| AT-I05-2 | 완료 전 | 409. `error.code=RESULT_NOT_READY`이면 B2가 기다린다(코드 확인 필요, O-10) |
| AT-I05-3 | UNSUPPORTED Job | 422(코드 확인 필요, O-10) |
| AT-I05-4 | 없는 Job | 404 `AI_JOB_NOT_FOUND` |
| AT-I05-5 | 같은 Job 2회 | 같은 결과(값·배열 순서) |
| AT-I05-6 | FALLBACK | `executed_model_version` ∈ I02의 `fallback_model_versions`, `fallback_reason_code` 있음(`examples/26`) |
| AT-I05-7 | 산술·주차·Before/After | `check_contract.py`의 결과 검사 규칙 통과(합계·변화율·구간·scenario_runs) |

## 2. I03 멱등성 시험 (핵심)

CONTRACT 4장 I03 멱등 항목: "I03는 simulation_id와 정규화된 전체 내부 요청 해시를 멱등 기준으로 삼는다. 동일 요청은 동일 ai_job_id와 최초 202 응답을 반환한다. 다르면 409. 이 보장이 구현되고 시험된 후에만 Spring이 … I03를 재전송할 수 있다."

### 2.1 A 단계 (AI 직접)

| ID | 동작 | 기대 결과 | 증거 |
|---|---|---|---|
| AT-I03-1 | `examples/14` (simulation_id = 새 값 S1) | 202 `examples/15` 구조, `ai_job_id`=J1 | 응답 |
| AT-I03-2 | 같은 S1·같은 본문 재전송 | 202, `ai_job_id`=J1, 응답 본문이 최초 202와 같음 | 두 응답 비교 |
| AT-I03-3 | 같은 S1·키 순서만 다른 본문 | AT-I03-2와 같음(정규화 해시) | 〃 |
| AT-I03-4 | 같은 S1·다른 payload(예: `model_version` 또는 `simulation_request.fee` 변경) | **409** `ApiError`. 새 Job 없음. `error.code`는 확인 필요(B1 javadoc은 `IDEMPOTENCY_CONFLICT` 가정, O-09) | 응답, ai_job 행 수 |
| AT-I03-5 | 같은 S1·같은 본문을 동시에 10건 | 모두 202·같은 J1, ai_job 1행 | 응답, DB |
| AT-I03-6 | AI 재시작 후 S1 재전송 | 202·J1(영속 저장에서 찾음) | 재시작 전후 응답 |
| AT-I03-7 | AI 재시작 후 I04(J1), I05(J1) | 기존 Job 상태·결과 그대로 또는 저장된 실패 사유. 새 Job으로 대체하지 않음 | 응답 |
| AT-I03-8 | 다른 simulation_id S2·같은 내용 | 새 Job J2 ≠ J1 | 응답 |
| AT-I03-9 | 스키마 위반(필수 누락) | 400, Job 없음 | DB |

**중복 Job 수 확인** (AI 측, ai_job 테이블 이름·컬럼은 AI 확정 후 맞춘다):

```sql
-- simulation_id당 Job은 1개여야 한다(0행이어야 정상)
SELECT simulation_id, count(*) FROM ai_job GROUP BY simulation_id HAVING count(*) > 1;
```

AI 접근 로그에서 같은 simulation_id의 I03 요청 수(재전송 포함)와 생성된 Job 수(1)를 함께 기록한다. "요청은 N번, Job은 1개"가 증거다.

### 2.2 B 단계 (Spring 경유)

Spring(B1 HTTP 클라이언트) + AI + PostgreSQL을 compose로 띄운다. B2 DB 확인 SQL:

```sql
-- B2: Simulation당 ai_job_id 1개, 다른 Simulation과 겹치지 않음(UNIQUE 제약도 있음)
SELECT simulation_id, status, dispatch_state, ai_job_id, attempts, version FROM simulation ORDER BY created_at;
SELECT count(*) AS sims, count(ai_job_id) AS with_job, count(DISTINCT ai_job_id) AS distinct_jobs FROM simulation;
```

B2 앱 로그: worker DEBUG(`LOGGING_LEVEL_COM_WHATIF_SIMULATION_WORKER=DEBUG`)의 `worker tick processed` 줄에서 결과가 `DISPATCHED`인 수 = I03 응답을 받아 ai_job_id를 저장한 수(`compose-multi-e2e.ps1`이 같은 방식으로 센다). `I03 may have been sent before and I03 resend is not allowed`는 재전송을 막은 기록이다.

| ID | 동작 | 기대 결과 |
|---|---|---|
| AT-B-1 | P05→P06→P07→P08 (`examples/06`) | ACCEPTANCE E02~E05. 결과가 AI I05 결과와 값까지 같음 |
| AT-B-2 | P06 20건 | Simulation 20 = AI Job 20, `distinct_jobs`=20, AI 쪽 중복 0 |
| AT-B-3 | 다중 앱(App A+B, `compose.multi-test.yml` 방식) 20건 | 위와 같음, B2 `DISPATCHED` 합계 20 |
| AT-B-4 | **응답 유실(재전송 금지 상태)**: I03는 AI에 도달했지만 Spring이 ai_job_id를 저장하기 전에 앱을 SIGKILL | `i03-resend-allowed=false`: 다음 worker가 I03를 보내지 않고 deadline 뒤 `FAILED AI_TIMEOUT`. AI에는 Job 1개(고아). 현재 정책대로의 결과로 기록 |
| AT-B-5 | AI 재시작(작업 진행 중) | Spring은 같은 ai_job_id로 I04 계속, 완료 또는 저장된 실패 사유(E11) |
| AT-B-6 | Spring 재시작(ai_job_id 저장 후) | I04부터 재개, I03 재송신 없음(E10 앞부분) |
| AT-B-7 | 없는 Job(AI DB 초기화) | `FAILED`, 새 Job 만들지 않음 |
| AT-B-8 | 잘못된 결과(합계 오염, 다른 snapshot) — AI 시험용 응답 | `FAILED AI_RESPONSE_INVALID`(E14). B1 Validator 완성 후 |
| AT-B-9 | I03 409(다른 payload) | B2는 재전송 없이 `FAILED` + 원인 코드 보존(`dispatchFailed`) |
| AT-B-10 | AI I04가 `UNSUPPORTED` + 422 계열 `error.code`(AT-I04-5 입력) | P07 200 `status=UNSUPPORTED`, `error.code`=AI 코드, `request_id`=최초 P06 요청, `current_step=null`, `poll_after_ms=0`, progress 유지. P08 422 같은 코드. 결과 행 없음, 이후 I04 호출 없음. (Stub으로는 `SimulationWorkerUnsupportedIT`에서 확인, 실제 AI 미확인) |
| AT-B-11 | AI I04가 `UNSUPPORTED`인데 `error` 없음 또는 `ApiErrorCode`에 없는 코드(예: `UNSUPPORTED_TARGET_WEEK`) | P07 `UNSUPPORTED` + `error=null`(B2가 코드를 만들지 않음), P08 422 `UNSUPPORTED_FACILITY`(잠정, O-05). 이 결과를 기록하고 계약 결정(O-02·O-06)에 넘긴다 |
| AT-B-12 | I04 연결 실패·timeout·5xx 중 | UNSUPPORTED가 되지 않는다. I04는 deadline 안 재시도, 끝내 실패하면 `FAILED`(원인 코드) 또는 `AI_TIMEOUT` |

AT-B-4의 "응답 유실" 만드는 법(둘 중 하나, 시험 전용):
- 실제 kill: AI에 지연(예: I03 처리 5초)을 주는 시험 설정 + 그 사이 `docker kill` (AI 측 시험 설정 필요).
- SQL 상태 주입: `compose-e2e.ps1`의 R-E처럼 `ai_job_id` 없음 + 이미 claim된 행을 만든다. 이때는 AI에 실제 I03 기록이 있는지 별도로 맞춰야 한다.

## 3. 결과 판정과 기록 위치

- PASS 조건: 각 ID의 기대 결과 + 증거(응답 원문, SQL 결과, 로그 줄)가 있을 것. 증거 없는 PASS는 쓰지 않는다.
- 기록: 이 표를 복사해 날짜별 결과 파일로 남기고, ACCEPTANCE의 E09·E10·E11 등 대응 ID에 연결한다.
- Fixture로 통과한 B2 E2E 결과를 이 문서의 PASS로 옮기지 않는다.

## 4. `i03-resend-allowed`를 true로 바꾸는 조건

현재 값: `false`(`backend/backend2/app/src/main/resources/application.yml`). 다음이 **모두** 기록으로 남은 뒤에만 설정 변경을 제안한다(운영 코드 변경 없이 설정값만).

1. AT-I03-1~AT-I03-9 PASS (AI 담당 기록).
2. AT-I03-4의 409 `error.code`가 확정되고, B1이 그것을 `ApiErrorCode.IDEMPOTENCY_CONFLICT`로 매핑(B2는 이 코드면 재전송 없이 종료).
3. B1 `HttpInternalAiClient`가 I03를 **자동 재시도하지 않음**(재전송은 B2 worker만 결정, `AiClientException` javadoc).
4. true로 둔 시험 실행에서 AT-B-4를 다시 실행 → 같은 ai_job_id로 복구되어 `COMPLETED`, AI Job 1개, B2 `distinct_jobs` 증가 없음.
5. 다중 앱(AT-B-3)과 AI 재시작(AT-B-5)을 true 상태에서 재실행해 중복 Job 0.

변경 자체는 B2·B1·AI가 함께 확인한 뒤 별도 작업으로 한다.
