# Phase 5D — 계약 정합성·안정성 보완 (Backend2)

> **기록용 문서(2026-10-24 시점).** 여기 적힌 UNSUPPORTED 원인·steps·P08 코드 규칙(422 계열 코드 보존, 원인 없으면 `error=null`, P08 기본값 `UNSUPPORTED_FACILITY` 등)은 **CONTRACT 1.3.1 이전의 잠정 정책이며 지금은 쓰지 않는다.** 현재 정책(공동 브랜치 `feature/b1-api-error-codes`):
> - I04 UNSUPPORTED는 허용 원인 4개(`UNSUPPORTED_FACILITY`, `OUT_OF_SUPPORTED_RANGE`, `UNSUPPORTED_MOCK_SCENARIO`, `UNSUPPORTED_TARGET_WEEK`)일 때만 UNSUPPORTED이고, failed_step은 AI가 준 단계, 없으면 PREDICT다.
> - 원인이 없거나 목록 밖이면 FAILED + `AI_RESPONSE_INVALID`다. 정상·비정상 모두 DB 시계 기준 deadline 뒤에 도착하면 FAILED + `AI_TIMEOUT`이다.
> - P08 UNSUPPORTED 422 `error.code`는 저장된 원인 그대로다.
> - 1.3.1 이전 원인 없는 행은 조회 시 FAILED + `AI_RESPONSE_INVALID`(failed_step PREDICT) / P08 500으로 보인다.
>
> 현재 동작은 [BACKEND2_HANDOFF.md](BACKEND2_HANDOFF.md)와 [FRONTEND_INTEGRATION.md](FRONTEND_INTEGRATION.md)를 기준으로 한다.

2026-10-24, 브랜치 `backend2/final-contract-hardening`(코드 커밋 `f049599`, 이후 PR #9 문서가 들어간 main `478a22b`를 병합).
이 문서는 Phase 5D의 **상세 수정·테스트 기록**이다. 전체 요약과 인수인계는 [BACKEND2_HANDOFF.md](BACKEND2_HANDOFF.md)를 본다.

모든 검증은 실제 PostgreSQL + B2 테스트 전용 Stub AI(`ScriptedAiClient`)로 했다. **실제 AI 서버와는 시험하지 않았다(MOCK/Stub 검증).**

## 1. 수정 사항

| # | 수정 전 문제 | 수정 후 동작 | 파일 |
|---|---|---|---|
| A | I04 `UNSUPPORTED`를 "정책 미확정"으로 보고 상태를 바꾸지 않은 채 계속 폴링했다. deadline(180초)이 지나면 `FAILED`+`AI_TIMEOUT`으로 끝나 실제 원인(지원 불가)이 사라졌다 | I04가 명시적으로 `UNSUPPORTED`를 주면 Public `UNSUPPORTED`로 종료한다. `dispatch_state=DONE`, `lease_until=NULL`, `current_step=NULL`, progress·`ai_job_id` 보존, 결과 행 없음, 이후 claim·폴링 없음. 소유자(version·lease)이고 **DB 시계로 deadline 전일 때만** 바꾸며, deadline이 지났으면 계약 5장 UNSUPPORTED·FAILED 종료 항목대로 `FAILED`+`AI_TIMEOUT` | `AiStatusMapper`, `SimulationJobProcessor`, `SimulationRepository`·`JdbcSimulationRepository.finishUnsupported`, `SimulationState.toUnsupported(code, failedStep)`, `JobOutcome.UNSUPPORTED` |
| B1 | I03 직전 확인(`renewLease`)이 소유권만 보고 deadline은 보지 않았다. claim 직후 deadline 사전 확인은 앱 시계라서, **앱 시계가 DB보다 느리면 DB 기준 deadline이 지난 뒤에도 I03를 보냈다** | `renewLease`에 `now() < deadline_at`(DB 시계)을 더했다. 연장이 안 되면 deadline 종료를 시도하고(`FAILED`+`AI_TIMEOUT`), 아니면 소유권 상실로 손을 뗀다 | `JdbcSimulationRepository.RENEW_LEASE`, `SimulationJobProcessor.dispatch` |
| B2 | `updated_at`은 앱 시계 값을 그대로 썼다. 앱 시계가 접수한 인스턴스보다 느린 인스턴스가 갱신하면 `CHECK(updated_at >= created_at)` 위반 → 처리 ERROR → lease 만료 후 같은 실패 반복. **deadline 종료도 같은 이유로 실패해 작업이 RUNNING에 남았다**(수정 전 코드로 테스트 4건 재현) | 소유자 갱신 4종(상태 변경·deadline 종료·완료·UNSUPPORTED)이 `updated_at = GREATEST(:updated_at, updated_at)`. 뒤로 가지 않고 CHECK를 지킨다 | `JdbcSimulationRepository` |

바꾸지 않은 것:
- P04~P06
- Idempotency·해시
- Plan 정책
- 결과 저장 구조
- DB 스키마
- worker 설정값(tick 2초, lease 30초, deadline 180초, connect 2초·read 5초, 재시도 2/4/8초·최대 10초, `i03-resend-allowed=false`)

### UNSUPPORTED 원인·단계 규칙

- **원인(`error_jsonb`):** I04 `error.code`가 B1 `ApiErrorCode`의 422 계열 코드일 때만 그 코드로 저장한다. 해당 코드는 `UNSUPPORTED_FACILITY`, `OUT_OF_SUPPORTED_RANGE`, `UNCONFIRMED_ATTRIBUTES`, `INVALID_SCENARIO`, `UNSUPPORTED_MOCK_SCENARIO`다. `request_id`는 최초 P06 요청 ID를 쓴다(C3).
  - 코드가 없거나, 계약 enum 밖이거나(예: `UNSUPPORTED_TARGET_WEEK`), 5xx 코드이면 **새 코드를 만들지 않고 `error=null`**로 둔다. AI가 준 코드는 WARN 로그에만 남는다.
- **실패 단계(`failed_step`):** AI `steps`에 `FAILED` 단계가 있을 때만 기록한다. 추측하지 않는다.
- **연결 오류·HTTP timeout·5xx:** I04 응답이 아니라 `AiClientException`이므로 UNSUPPORTED가 되지 않는다. 기존대로 처리한다.
  - retryable이면 deadline 안에서 재시도한다.
  - 그 외에는 FAILED가 된다.

## 2. 시계 분석 결과

| 경로 | 기준 시계 | 판정 |
|---|---|---|
| claim(`next_attempt_at`, lease) | DB `now()` | 문제 없음 |
| 소유자 조건(`lease_until > now()`) | DB | 문제 없음 |
| 재시도·폴링 예약, deadline 상한 | DB | 문제 없음 |
| deadline 종료·완료·UNSUPPORTED 전환 | DB | 문제 없음 |
| claim 직후 deadline 사전 확인 | 앱 | DB 조회를 줄이는 용도다. 앱이 빠르면 DB 종료 조건이 0건이라 그대로 진행한다(테스트로 확인). 앱이 느린 경우는 B1 수정으로 해결 |
| I03 직전 확인 | DB(수정 후) | B1 |
| `updated_at` | 앱(뒤로 가지 않게 보정) | B2 |
| `created_at`·`deadline_at`(P06 접수) | 앱 | 접수 시 한 번 고정되는 값이다. 비교는 항상 DB `now()`로 한다. 앱·DB 차이만큼 180초 구간이 밀리지만 중복 I03나 판정 불일치는 없다. P06 로직을 바꾸지 않으려고 그대로 두었다 |

**한계:**
- I03 직전에 확인한 뒤 실제로 보내는 사이에 deadline이 지날 수 있다. 그 경우 받은 `ai_job_id`는 저장하고 재전송 없이 `AI_TIMEOUT`으로 끝난다(테스트로 확인).
- I03 응답이 유실되면 AI 쪽에는 Job이 남을 수 있다.
- 따라서 **외부 호출의 exactly-once는 보장하지 않는다.** 최종 중복 방지는 AI I03 멱등성(simulation_id UNIQUE + request hash)에 달려 있다.

## 3. P07·P08 계약 정합성

| 항목 | 현재 동작 | 판정 |
|---|---|---|
| 상태 6개, 단계 3개 | enum·DB CHECK로 고정 | 일치 |
| QUEUED | `current_step=null`, 단계 모두 PENDING | 일치 |
| RUNNING, 단계 정보 없음 | DISPATCH COMPLETED / PREDICT RUNNING / SAVE_RESULT PENDING([잠정]) | RUNNING은 I03 접수 뒤에만 생기므로 DISPATCH 완료는 사실이다. PREDICT RUNNING은 AI RUNNING에서 추론한 값 |
| terminal | `current_step=null`, `poll_after_ms=0` | 일치 |
| 진행 중 | `poll_after_ms=2000` | 일치 |
| UNSUPPORTED + `failed_step` | 앞 COMPLETED / 해당 FAILED / 뒤 SKIPPED | 권장 정책과 일치 |
| UNSUPPORTED, `failed_step` 없음 | 모두 SKIPPED([잠정]) | **권장 정책과 다름**: I03가 끝났는데 DISPATCH도 SKIPPED로 보인다. 화면 표시 문제이고 OpenAPI 위반은 아니다. 1.3.1 UNSUPPORTED 단계 규칙 결정 때 `StepsCalculator`만 바꾸면 된다(이번에는 변경하지 않음) |
| P08 | COMPLETED·FALLBACK 200(저장 JSONB 그대로), QUEUED·RUNNING 409, UNSUPPORTED 422, FAILED 500 | 일치 |
| P08 UNSUPPORTED 코드 | 저장된 422 코드 그대로. 원인이 없으면 `UNSUPPORTED_FACILITY`([잠정] 기본값) | 원인 없는 UNSUPPORTED에서 P07 `error=null`인데 P08은 `UNSUPPORTED_FACILITY`로 나온다. 결정 필요(5장) |

## 4. 신규·변경 테스트

| 구분 | 테스트 | 건수 |
|---|---|---|
| 신규 JUnit | `AiStatusMapperTest.unsupportedCauseAndStep` | 1 |
| 신규 JDBC | `SimulationWorkerUnsupportedIT`: RUNNING→UNSUPPORTED(원인·단계·progress 보존, 결과 없음, 폴링 중단), QUEUED→UNSUPPORTED(error null), 계약 밖 코드 미생성, P07/P08 표현, deadline 후 응답→AI_TIMEOUT, lease 상실 후 늦은 응답 차단, 종료 상태 덮어쓰기 차단, worker 3개 경쟁(I04 1회·종료 1회) | 8 |
| 신규 JDBC | `SimulationWorkerClockIT`: 앱 시계 빠름(조기 종료 없음), 앱 시계 느림(DB deadline 후 I03 없음), 느린 인스턴스 상태 갱신, 느린 인스턴스 deadline 종료, deadline 직전 claim, 저장소 `updated_at` 단조 | 6 |
| **정책 변경으로 기대값 변경** | `AiStatusMapperTest.unsupportedAndInvalid` 첫 단언(`UNSUPPORTED_DEFERRED`→`UNSUPPORTED`), `SimulationWorkerIT.unsupportedDeferred`→`unsupportedTerminates`(RUNNING 유지→UNSUPPORTED 종료) | 2(건수 변화 없음) |
| 컴파일 맞춤 | `HookedRepositories`, `FailingSimulationRepository`에 `finishUnsupported` 위임 1개씩 | - |

수정 전 코드로 신규 JDBC를 실행했을 때 B2 결함 테스트 4건이 실패했다: `SimulationWorkerClockIT`의 느린 앱 시계 3건과 저장소 단조 1건. 모두 CHECK 위반에 따른 ERROR였다. 수정 후 121/121 통과.

### 회귀 테스트 (2026-10-24, 이 브랜치 작업 트리)

| 항목 | 기준(5C-3) | 결과 |
|---|---|---|
| clean build + JUnit | 248 | 249 PASS(기존 248 + 신규 1), FAIL 0, SKIP 0 |
| JDBC 통합 | 107 | 121 PASS(기존 107 + 신규 14), FAIL 0 |
| 앱 HTTP 통합 | 51 PASS / 2 SKIP | 51 PASS / 2 SKIP(B1 Fixture MOCK 범위, 기존과 같음) / FAIL 0 |
| OpenAPI 응답 검사 | 50건 오류 0 | 50건 오류 0, 음성 대조 정상 |
| DB 테스트 | 143 | 143 PASS |
| 단일 앱 Compose E2E | 66 | 66 PASS |
| 다중 앱 Compose E2E | 58 | 58 PASS(OWNERSHIP_LOST 0) |

- Docker 컨테이너·볼륨: 실행 전후 모두 0개
- `git diff --check`: 문제 없음

## 5. 다른 팀에 넘길 것

**B1:**
- `InternalAiClient.getJobStatus`가 I04 `UNSUPPORTED`를 예외로 바꾸지 말고 `JobStatus(status="UNSUPPORTED", error=...)` **응답으로** 돌려줘야 한다. B2는 그 응답으로만 UNSUPPORTED 종료를 한다.
- 연결 실패·timeout·5xx는 지금처럼 `AiClientException`이다(`retryable`은 I04/I05만).
- `ApiErrorCode`에 계약 6장 Core 결과 범위 항목의 `UNSUPPORTED_TARGET_WEEK`가 없다. 추가 여부와 HTTP 상태(422?)는 계약 담당과 정한다. 추가되면 B2는 코드 변경 없이 보존한다(422 계열이면).
- `HttpInternalAiClient`, MOCK 범위 판정, `AiResultValidator` 규칙은 기존 차단 사항 그대로다.

**AI:**
- I04 `UNSUPPORTED`는 **최종 판정일 때만** 보낸다(일시 장애에는 쓰지 않는다).
- `error.code`는 위 422 계열 공개 코드 중 하나로 채운다. 지원 불가 단계가 있으면 `steps`에 `FAILED`로 표시한다.
- I03 멱등(같은 simulation_id·같은 hash → 같은 `ai_job_id`, 다른 hash → 409)과 재시작 후 Job 복구는 여전히 필수다. B2는 `i03-resend-allowed=false`로 재전송하지 않는다.

**계약 담당(1.3.1):**
- UNSUPPORTED의 error 필수 여부
- 원인 없는 UNSUPPORTED의 P08 코드(현재 `UNSUPPORTED_FACILITY` 기본값)
- `failed_step` 없는 UNSUPPORTED와 I03 접수 뒤 QUEUED의 단계 표시
- deadline 직후 AI 실패 코드와 `AI_TIMEOUT` 중 어느 쪽을 우선할지(현재는 AI FAILED 응답이 deadline 직후 도착하면 그 원인으로 FAILED)

## 6. B2에서 더 고칠 필요가 없는 부분 / 재검증 항목

**더 고칠 필요 없음(다른 팀 결과와 무관):**
- 큐·lease·version 소유권
- 시계 기준
- UNSUPPORTED·FAILED·deadline 종료
- 결과 저장 원자성
- P07/P08 상태 코드 매핑

**다른 팀 구현 뒤 재검증:**
1. B1 HTTP 클라이언트 연결 후 실제 I04 `UNSUPPORTED` 응답으로 위 Stub 테스트와 같은 결과인지 확인한다(`AI_ACCEPTANCE_TESTS.md` B 단계).
2. AI 멱등 I03로 `i03-resend-allowed=true` 전환 여부를 결정한다.
3. 1.3.1 결정 후 `StepsCalculator`·`SimulationResultQueryService` 기본값을 반영한다.
4. 여러 호스트 배포 시 NTP 동기화를 확인한다. 시계가 어긋나도 판정은 DB 기준이지만 `updated_at` 표시와 180초 구간이 밀린다.

## 7. 실제 AI·AWS 관련 남은 제한

- 실제 AI·B1 HTTP 클라이언트가 없어 실 연동 시험을 하지 않았다.
- AWS 미배포다. 다중 호스트 시계 차이는 테스트에서 `Clock.offset`으로만 흉내 냈다.
- 5C-3 P2 중 처리 상태:

| 항목 | 상태 |
|---|---|
| P2-1(시계 혼용) | 이번에 해결 |
| P2-2(DB 장애 시 경고 로그 반복) | 그대로 |
| P2-3(커넥션 풀 기본값) | 그대로 |
| P2-4(테스트 전용 도메인 코드) | 그대로 |
| P2-5(로그 회전·JVM 메모리) | 그대로 |
