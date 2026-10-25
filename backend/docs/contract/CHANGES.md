# v1.3 → v1.3.1 변경 (2026-10-24 작성, 2026-10-25 B2 결정·#16 구현 반영)

B2 구현(C1~C5, 2026-10-15 B1·B2 합의)보다 뒤처진 계약을 맞추고 공통 오류 코드를 정리했다. 결과(P08) 형태는 바뀌지 않는다.

## 버전 표기

- openapi `info.version`: 1.3.0 → 1.3.1. CONTRACT.md·README.md 제목도 v1.3.1.
- 응답의 `contract_version`은 결과(P08) 스키마 버전이며, 1.3.1은 결과 형태를 바꾸지 않아 **1.3.0을 유지**한다. examples 11·25와 서버 코드는 바뀌지 않는다.
- 파일 이름 `openapi_v1.3.yaml`/`.json`은 그대로 둔다(빌드·검사 스크립트·문서가 이 이름을 참조).

## 확정 반영

| ID | 내용 | CONTRACT 위치 |
|---|---|---|
| C1 | `simulation.fallback_model_versions_jsonb` jsonb NOT NULL DEFAULT '[]', 배열. I02가 준 목록을 저장해 결과 검증에 쓴다 | 5장 FALLBACK, 8장 |
| C2 | steps[]는 저장하지 않고 계산. `simulation.failed_step` nullable. 진행 중 앞 COMPLETED/현재 RUNNING/뒤 PENDING, COMPLETED·FALLBACK 전부 COMPLETED, FAILED 앞 COMPLETED/failed_step FAILED/뒤 SKIPPED. examples 09·10·23과 일치 | 5장, 8장 |
| C3 | `simulation.request_id` varchar(100) NOT NULL = 최초 P06 request_id. 저장 error.request_id는 이 값, P07 응답 헤더 X-Request-Id는 조회 요청 자신의 ID | 8장 |
| C4 | dispatch_state PENDING/POLLING/DONE(IN_PROGRESS 없음). 점유는 lease_until > now()와 version. 재시도 attempts·next_attempt_at, 상한 deadline_at. PENDING의 I03 재전송은 44행 조건 충족 뒤에만, lease 만료된 POLLING은 I04부터 복구. DONE 전환은 결과·오류 저장과 한 트랜잭션 | 4장 |
| C5 | plan DRAFT/SEALED 규칙과 CHECK 4개(`ck_plan_draft_structure`, `ck_plan_sealed`, `ck_plan_structure_pair`, `ck_plan_no_structure_empty_attributes`), B2 SQL 식 그대로 | 8장 |
| Flyway | `V{yyyyMMddHHmm}__{b1\|b2}_{설명}.sql`, 중복 금지, main 최신보다 큰 버전, 머지 직전 재확인, 폴더로 소유 구분, B2→B1 FK 금지, 적용된 파일 수정 금지 (이전 문구 "B1 = V1_xx, B2 = V2_xx" 삭제) | 4장 |
| 오류 코드 4개 | ROUTE_NOT_FOUND 404, METHOD_NOT_ALLOWED 405(Allow 헤더 유지), NOT_ACCEPTABLE 406, UNSUPPORTED_MEDIA_TYPE 415. 공통 ApiError, request_id 포함, message=코드 이름 | 8장, openapi ErrorDetail.code |
| 업무 코드 5개 | INVALID_DATE_RANGE, INVALID_TIME_RANGE, FREE_WITH_AMOUNT, UNDECIDED_WITH_AMOUNT, PAID_ALL_ZERO (조건은 B1 BasicScenarioValidator 실제 동작) | 1장, 8장 표 |
| 공통 오류 코드 표 | 코드/HTTP/의미/사용 API/구분(공개·업무·내부) 신설. openapi `ErrorDetail.code` description에 공개 코드 목록(enum은 두지 않음) | 8장 |
| X-Request-Id | 헤더 이름·형식 `^[A-Za-z0-9_-]{1,100}$`. Public 요청은 선택이고 이 형식은 권장 형식(형식 밖이거나 없으면 `REQ_`+32자 생성, 거절 안 함. openapi `XRequestId` 요청 헤더에는 pattern 없음, `XRequestIdInternal`·응답 헤더는 pattern 유지), 모든 Public 응답에 반환(= error.request_id), Spring→AI I01~I05 필수(H01 선택). AI 응답 헤더 반환 여부는 AI 확인. openapi `components.parameters.XRequestId`·`XRequestIdInternal`, `components.headers.XRequestId` | 8장, openapi |
| O-01 | QUEUED는 current_step=null, steps 모두 PENDING(I03 수락 뒤도 같음). B2 구현 기준 | 5장 |
| O-03 | AI RUNNING이 단계를 주지 않으면 Public은 PREDICT RUNNING으로 표시(Public 표시만 확정, AI가 단계를 항상 줄지는 AI 확인). B2 구현 기준 | 5장 |
| O-04 | poll_after_ms: QUEUED·RUNNING(202 포함) 2000, terminal 0. 배포값은 설정, 202 최소 500 유지. B2 구현 기준 | 5장 |
| O-06 | I04 UNSUPPORTED → 즉시 Public UNSUPPORTED 종료(DONE, 결과 없음, 이후 호출 없음), deadline 뒤 도착은 FAILED+AI_TIMEOUT, 통신 오류는 UNSUPPORTED 아님. error·steps는 O-02 결정 대기. B2 PR #10 구현 기준 | 5장 |
| O-07 | I03 재전송은 설정 기본 false. 44행 조건이 AI 멱등 시험 기록으로 확인되고 O-09가 정해진 뒤에만 true. B2 구현 기준 | 4장 |
| O-08 | 공개 JSON 객체 키 순서는 의미 없음(값·배열 순서·숫자 표기는 보존). public_request_hash는 소문자 hex 64자, DB CHECK 없음. B2 구현 기준 | 8장 |
| D-6 | simulation_id `SIM_`, plan_id `PLN_` 접두어의 불투명 문자열(1~100자), 클라이언트는 접두어 뒤를 해석하지 않음. B2 구현 기준 | 8장 |

## B2 결정 완료 (2026-10-25)

| ID | 내용 | CONTRACT 위치 |
|---|---|---|
| O-02 | UNSUPPORTED는 원인 error 필수. UNSUPPORTED_TARGET_WEEK(422)를 공개 코드로 추가. failed_step은 AI가 준 단계, 없으면 PREDICT(**확정, 구현 완료 #16**). steps는 failed_step이 있는 FAILED와 같은 계산(구현 완료 #16) | 5장 53행, 8장 표 |
| O-02 정책 | I04 UNSUPPORTED인데 원인 코드가 없거나 허용 목록 밖 → Public FAILED + AI_RESPONSE_INVALID, P08 500 SIMULATION_FAILED. 임의로 UNSUPPORTED_FACILITY 등으로 바꾸지 않음. 이때 failed_step도 O-02와 같음(확정, 구현 완료 #16) | 5장 53행, 8장 표 AI_RESPONSE_INVALID |
| O-05 | P08 UNSUPPORTED 422의 error.code = status.error.code(UNSUPPORTED_FACILITY 기본값 없음). FAILED 500 = SIMULATION_FAILED | 5장 56행 |
| O-05 기존 행 | 1.3.1 이전에 error 없이 저장된 UNSUPPORTED 행 → 조회 시 P07 FAILED + AI_RESPONSE_INVALID(failed_step PREDICT), P08 500 SIMULATION_FAILED. DB 행은 바꾸지 않고 조회 시 변환. 다른 코드로 대체 금지(2026-10-25 B1·B2 합의) | 5장 56행 |
| 허용 목록 | UNSUPPORTED 원인 = UNSUPPORTED_FACILITY, OUT_OF_SUPPORTED_RANGE, UNSUPPORTED_MOCK_SCENARIO, UNSUPPORTED_TARGET_WEEK. INVALID_SCENARIO·UNCONFIRMED_ATTRIBUTES 제외(접수 전 검증 코드) | 5장 53행, 8장 표 머리말·의미 칸 |
| 삭제 | DATA_SNAPSHOT_UNAVAILABLE(500): 근거·사용처 없음 → 오류 코드 표와 openapi `ErrorDetail.code` 설명에서 삭제 | 8장 표, openapi |

## AI 확인 대기 (잠정 규칙, 확정 아님)

현재 B1·B2 구현 기준을 CONTRACT 8장 "내부 API 4xx 처리"에 **잠정 규칙**으로 적었다. AI가 실제 상태·코드를 확인하면 확정하거나 고친다.

| ID | 잠정 규칙 | 남은 것 |
|---|---|---|
| O-09 | I03 409 → IDEMPOTENCY_CONFLICT, 재전송 없이 FAILED(DISPATCH). I03 422 → 공개 422 코드면 그 코드, 아니면 AI_RESPONSE_INVALID | AI가 넣는 error.code |
| O-10 | I05 409 RESULT_NOT_READY → B1 클라이언트 code=AI_UNAVAILABLE, aiCode=RESULT_NOT_READY, retryable=true. B2는 일반 재시도(attempts 증가)가 아니라 polling으로 처리(현재 `schedulePoll` 경로, B2 코드 변경 없음), 횟수 제한 없이 deadline까지, 넘기면 FAILED + AI_TIMEOUT(5장과 같음). RESULT_NOT_READY는 공개하지 않음. I05 422 → 코드와 관계없이 FAILED + AI_RESPONSE_INVALID(failed_step SAVE_RESULT, B1 클라이언트는 aiCode에 원래 코드 보존). UNSUPPORTED는 I04만 판정. I04·I05 404 AI_JOB_NOT_FOUND → B1 클라이언트 code=AI_UNAVAILABLE, aiCode=AI_JOB_NOT_FOUND, retryable=false라 새 Job 없이 즉시 FAILED. P07 status.error.code=AI_UNAVAILABLE(B1 클라이언트 전달값 그대로 저장), P08=SIMULATION_FAILED | AI 코드 확인. I05 422 failed_step SAVE_RESULT는 확정(B2 `fetchAndSaveResult`와 같음). I05 409 polling 경로는 #16에서 검증됨(`SimulationWorkerResultIT.resultNotReadyPollsUntilDeadline`·`otherI05ConflictFails`). |
| O-11 | X-Internal-Api-Key 실패(401·403)와 그 밖의 4xx → AI_UNAVAILABLE, 재시도 안 함. 키는 `AI_INTERNAL_API_KEY` | AI가 주는 상태(401/403)와 openapi 응답 목록 추가 여부 |

CONTRACT 8장 O-11 아래에 I04 UNSUPPORTED(허용 원인·원인 없음/목록 밖)·I05 422·I04/I05 404 AI_JOB_NOT_FOUND·I05 409·1.3.1 이전 error null 행의 최종 status·공개 error.code·failed_step·재시도·B1 클라이언트 전달값을 한 표로 정리했다(새 규칙 없음, 위 결정·잠정 규칙 요약).

그 밖의 AI 확인 사항(본문에 "AI 확인"으로 표시): O-03 AI RUNNING 단계 제공 여부, X-Request-Id 응답 헤더 반환 여부. 출처: `deploy/backend2/CONTRACT_OPEN_ITEMS.md`.

## 구현 완료 (#16, main `1c842f0`, 2026-10-25)

1.3.1 "반영 대기"였던 코드 항목은 모두 #16(`feature/b1-api-error-codes`)으로 main에 들어갔다. 공개 동작은 위 계약 문장과 같다.

| 항목 | 담당 | 구현·검증 |
|---|---|---|
| `ApiErrorCode` 4개 + UNSUPPORTED_TARGET_WEEK 추가, DATA_SNAPSHOT_UNAVAILABLE 삭제, ApiExceptionHandler 404/405/406/415 | B1 | `ApiErrorCodeContractTest`·`SpringErrorMappingTest`, bootRun curl로 404·405(Allow)·406·415 확인 |
| `AiErrorMapper` I05 422 → AI_RESPONSE_INVALID, I05 409 RESULT_NOT_READY → code=AI_UNAVAILABLE·aiCode=RESULT_NOT_READY·retryable=true(O-10 잠정) | B1 | `HttpInternalAiClientTest` |
| I05 409 polling(attempts 그대로, deadline 뒤 FAILED+AI_TIMEOUT·SAVE_RESULT) | B2 | `SimulationWorkerResultIT.resultNotReadyPollsUntilDeadline`, `otherI05ConflictFails` |
| `jobNotFoundFails` 가짜 클라이언트 값 → AI_UNAVAILABLE | B2 | `SimulationWorkerIT.jobNotFoundFails` |
| O-02·허용 목록: 원인 4개만 UNSUPPORTED, 원인 없음·목록 밖 → FAILED+AI_RESPONSE_INVALID, failed_step 없으면 PREDICT | B2 | `UnsupportedCause`, `AiStatusMapperTest.unsupportedCauseAndStep`·`unsupportedWithoutAllowedCauseFails`, `SimulationWorkerUnsupportedIT.targetWeekCauseIsPreserved`·`nonPublicCauseIsNotFabricated`·`queuedToUnsupportedWithoutCause` |
| O-05: P08 UNSUPPORTED_FACILITY 기본값 제거, 기존 error null 행 조회 시 변환 | B2 | `SimulationWorkerUnsupportedIT.legacyUnsupportedWithoutErrorConvertedOnRead`·`legacyUnsupportedWithStoredStepShownAsPredict`·`statusAndResultQueries` |
| UNSUPPORTED steps(FAILED와 같은 모양, CONFIRMED) | B2 | `StepsCalculatorTest.unsupportedLikeFailed` |
| deadline 뒤 도착한 UNSUPPORTED(정상·원인 없음) → FAILED+AI_TIMEOUT | B2 | `SimulationWorkerUnsupportedIT.unsupportedAfterDeadlineFailsWithTimeout`·`invalidUnsupportedAfterDeadlineFailsWithTimeout` |
| `FRONTEND_INTEGRATION.md` 1.3.1 반영(DATA_SNAPSHOT_UNAVAILABLE 삭제 포함) | B2 | #16 |

## 반영 대기

- 통합설계서(Word/PDF) DB 절과 부록 D: 1.3.1 미반영.

## 배포 전 DB 확인 (B1·B2 합의, B2 배포 체크리스트에 넣을 문장)

공유 DB(Lightsail 포함)에 1.3.1 코드를 올리기 전에 실행한다. 컬럼은 `V202610150137__b2_create_simulation.sql` 기준(status, error_jsonb).

```sql
-- (a) DATA_SNAPSHOT_UNAVAILABLE이 저장된 행 수 (0이어야 enum 삭제가 안전)
SELECT count(*) FROM simulation WHERE error_jsonb->>'code' = 'DATA_SNAPSHOT_UNAVAILABLE';

-- (b) UNSUPPORTED이고 error 없는 행 수 (O-05 조회 시 변환 대상)
SELECT count(*) FROM simulation
WHERE status = 'UNSUPPORTED' AND (error_jsonb IS NULL OR jsonb_typeof(error_jsonb) = 'null');

-- (c) 추가 확인: Flyway 적용 이력(b1 2개 + b2 3개가 버전 순, 모두 success = true)
SELECT installed_rank, version, script, success FROM flyway_schema_history ORDER BY installed_rank;
```

- 결과 기록: 배포 기록에 (a)·(b) 행 수와 (c) 결과를 적는다.
- (a)·(b)가 0이 아니면 배포를 보류하고 B1·B2가 확인한 뒤 진행한다. DB 행은 고치지 않는다(8장, 적용된 데이터는 조회 시 변환).

## 1.3.2 결정 대기 (B1·B2 합의, 아직 계약·코드 미반영)

| ID | 내용 | 담당 |
|---|---|---|
| D-1 | deadline 종료 정책 통일. deadline 전에 확정된 상태는 그대로 둔다. deadline 뒤(DB 시계) 새로 도착한 응답 — AI FAILED, AI_JOB_NOT_FOUND, I05 422 — 은 원래 코드가 아니라 FAILED+AI_TIMEOUT으로 끝낸다(UNSUPPORTED·결과 저장과 같은 규칙). 판정은 지금처럼 DB 시계 `now() < deadline_at`, 소유권(lease)·version 조건을 유지한다. 지금은 이 세 경우가 deadline 조건 없는 `fail()` 경로라 원래 코드로 저장될 수 있다(status는 어느 쪽이든 FAILED, 차이는 error.code) | 계약 문장 B1, 코드 B2 |
| D-2 | I05 404 AI_JOB_NOT_FOUND 테스트 추가(FAILED + AI_UNAVAILABLE, failed_step SAVE_RESULT, 새 Job 없음). 코드는 8장 표와 이미 같다 | B2 |

# v1.2 → v1.3 변경 비교

## A. v1.3 1차 수정(Word, 2026-10-12 오후)에서 바뀐 것

| 항목 | v1.2 | v1.3 |
|---|---|---|
| Before 정의 | 비교 가능한 과거 기준 방문수준(method=MOCK_FIXTURE, 자유 문자열 selection_rule) | 같은 모델에서 신규 프로그램만 제외한 예측(MODEL_WITHOUT_PROGRAM) |
| 비교 종류 | REFERENCE_BASELINE | MODEL_SCENARIO_DIFFERENCE, is_causal_effect=false 유지 |
| is_counterfactual | false 고정 | true 고정(모델상 가상 조건) |
| 아키텍처·처리 흐름 그림 | 단순 블록도 | DB worker·저장 후 완료·AWS Lightsail·오프라인 데이터 준비 반영 |
| 배포 | 호스팅 미정 | Cloudflare Pages + AWS Lightsail(서울) Docker Compose |
| 6.1 HTTP 표 | 부록 D와 불일치 | 부록 D와 일치 |

## B. 이번 검토에서 새로 보완한 것

| 영역 | 보완 내용 | 반영 위치 |
|---|---|---|
| 계약 불일치 | Word의 Before 값을 openapi YAML/JSON·fixture·검사·문서에 반영. contract_version 1.3.0, MOCK 모델 mock_fixture_1.3 | openapi_v1.3.*, examples, tests |
| 해석 정확성 | is_counterfactual 옆에 counterfactual_basis=MODEL_CONDITIONAL 추가. “프로그램 기여분만 남는다” 표현을 “같은 모델에서 프로그램 조건 유무에 따른 예측 차이, 순증·인과 아님”으로 교체. MODEL_CONDITIONAL_DIFFERENCE 해석 제한 코드 추가 | Baseline 스키마, CONTRACT 6A, Word 8.4·부록 D |
| 점추정 | target_definition.point_estimate_type 추가(MEAN/MEDIAN/MOCK_FIXED/UNSPECIFIED). “중앙값” 표현을 점추정으로 교체 | TargetDefinition, Word 2.3·8.4 |
| 증감률 범위 | Before 불확실성을 반영하지 않는 “참고 범위”로만 표시, 예측구간이라 부르지 않음 | CONTRACT 6A, Word 8.4 |
| 제외/유지 특징 | feature_group(NEW_PROGRAM / FACILITY_PROFILE / CALENDAR / HORIZON / KNOWN_CONCURRENT_EVENTS / MOCK_FIXTURE)을 applied_features에 필수로 추가. NEW_PROGRAM만 제외 | AppliedFeature, CONTRACT 6A, Word 부록 D 6 |
| Before 예측 가능성 | baseline.validation_status, provenance 추가. REAL은 VALIDATED일 때만 수치, 아니면 NOT_RUN + null + reason. 판정 기준값은 AI/Data 결정 사항으로 남김 | Baseline, CONTRACT 6A |
| 미반영 입력 | REAL에서 NEW_PROGRAM 특징 미적용이면 REUSED_WITH_PROGRAM, Before=After, 차이 0. MOCK에는 미적용 | ScenarioRun, 검사 스크립트 |
| 같은 모델 검증 | scenario_runs(WITH/WITHOUT 각 1건: model_version, snapshot, forecast_origin, feature_set_version, 대상 주차, 제외 그룹) 추가. B2가 응답 필드만으로 검증 | ScenarioRun, CONTRACT 6A 검증표 |
| FALLBACK 버전 | executed_model_version 추가(선택 모델 model_version과 분리), I02 응답에 fallback_model_versions 추가 | PredictionPayload, SimulationResult, AIValidateResponse |
| null 일관성 | Before null이면 주·기간 차이 모두 null + BASELINE_UNAVAILABLE, unavailable_metrics에 baseline | CONTRACT 6, 검사 스크립트 |
| MOCK 표현 | baseline.provenance=MOCK, validation_status=NOT_EVALUATED, point_estimate_type=MOCK_FIXED, limitations 문구 “모델 예측이나 검증 결과가 아님” | fixtures 11/17 |
| 처리 경로 fixture | 25(Before 미제공), 26(FALLBACK) MOCK 변형, 27(휴무일 입력) 추가. 24 → 27개 | examples, fixture_manifest |
| 검사 | 부정 사례 5 → 21개, 스키마 거절 사례 추가, YAML·JSON 일치 검사, 구버전 jsonschema RefResolver 제거 | tests/check_contract.py |
| 인수 기준 | E14a~E14d, E26, E27 추가 | ACCEPTANCE.md |
| 휴무일 지정 | operating_schedule.closed_dates(선택, 날짜 배열) 추가. 실제 운영일 = 기간 ∩ 요일 − 휴무일 − 검증된 시설 휴관. 정규화 형태(NormalizedSchedule)에서는 필수 [] | Schedule·NormalizedSchedule, CONTRACT 1, examples/27, 검사 |
| 백엔드 분배 | B1 = 기준 데이터 + 상태 없는 부품(입력 검증기·해시·AI 클라이언트·AI 결과 검증기·공통 오류), B2 = 상태를 가진 실행 흐름(Plan·접수·worker·상태/결과·배포). 업무량 약 15:85 → 약 50:50, Gradle 모듈·인터페이스로 코드 충돌 방지. API 소유(P01~P03 B1, P04~P08 B2)는 그대로 | CONTRACT 4·9, Word 4.1·9.3·부록 D 4·8·9, 아키텍처 그림 |

## 유지한 것

Public 8개 / Internal 5개 + Health 경로와 메서드, B1/B2 단일 Spring 모듈, FastAPI 별도 서비스, PostgreSQL 저장 경계, DRAFT→SEALED, Idempotency-Key, DB worker 복구, 저장 후 COMPLETED 공개, Mock 공통 시나리오와 수치(17,200 → 19,900), HTTP 오류 매핑, 기존 Backend2 코드 폐기 방침.

## Breaking change (구현 영향)

- SimulationResult·PredictionPayload: `executed_model_version`, `scenario_runs` 필수 추가. `baseline` 필드 구성 변경.
- AIValidateResponse: `fallback_model_versions` 필수 추가(Public ValidationResponse는 변경 없음).
- AppliedFeature: `feature_group` 필수 추가.
- TargetDefinition: `point_estimate_type` 필수 추가.
- NormalizedScenario(내부 요청·결과 plan.scenario)의 operating_schedule: `closed_dates` 필수(Public 입력에서는 선택).
- Comparison.comparison_type 값 변경.
v1.2 fixture와 DTO는 v1.3 검사에서 거절되므로 함께 쓰지 않는다.
