# Backend2 인수인계

2026-10-24 최신화, 브랜치 `backend2/final-contract-hardening`(main `478a22b` + Phase 5D 코드 `f049599`). 계약 기준은 `backend/docs/contract/` v1.3이다.
Phase 5D 변경 요약은 2-1장, 남은 제한은 10장에 있다.
자세한 내용은 아래 링크 문서에 있고, 이 문서는 전체 지도와 시연 전 점검만 담는다.

| 문서 | 내용 |
|---|---|
| [README.md](README.md) | Docker Compose 실행, 환경변수, Healthcheck, E2E 스크립트 |
| [FRONTEND_INTEGRATION.md](FRONTEND_INTEGRATION.md) | Frontend용 P01~P08 연동 가이드 |
| [AI_ACCEPTANCE_TESTS.md](AI_ACCEPTANCE_TESTS.md) | 실제 AI 연동 수용 테스트, `i03-resend-allowed` 변경 조건 |
| [CONTRACT_OPEN_ITEMS.md](CONTRACT_OPEN_ITEMS.md) | CONTRACT 1.3.1 결정 대기 항목(O-01~O-13) |
| [INTEGRATION_BLOCKERS.md](INTEGRATION_BLOCKERS.md) | 팀 통합 차단 사항과 담당자별 완료 조건, B2 해결 사항(1-1장) |
| [PHASE5D_HARDENING.md](PHASE5D_HARDENING.md) | Phase 5D 상세 수정·시계 분석·테스트 기록 |
| [db-drafts/README.md](db-drafts/README.md) | B2 테이블 설계 합의(C1~C5), DB 테스트 143건 |
| `backend/README.md` | B1 작성. 모듈 규칙, Flyway 파일 이름 규칙, B1 TODO |

## 1. 담당 범위 (CONTRACT 4장)

- `backend/backend2/simulation`: P04~P08 서비스, Idempotency, DB worker, 상태 전이, B2 테이블(plan, simulation, simulation_result) Repository.
- `backend/backend2/app`: Spring Boot 실행 진입점, HTTP 컨트롤러, Bean 조립, `application.yml`, B2 Flyway SQL(`db/migration/b2`).
- `deploy/backend2`: 이미지·Compose·E2E 스크립트·DB 테스트·문서.
- 범위 밖: B1(`backend/backend1`: 오류 응답, request_id, CORS, 정규화·검증, 시설, Canonical 해시, AI 클라이언트·결과 검증기), AI(`ai/`), Frontend.

## 2. 구현 완료 기능

| 기능 | 내용 | 검증 |
|---|---|---|
| P04 설명 구조화 | 입력 정규화 → I01 → 후보 검증(근거 문자열·출처 필드·개수) → DRAFT Plan 저장 | `PlanStructureHttpIT`, `StructureServiceTest` |
| P05 사전 검증 | B1 정규화·업무 검증, 시설·Plan·속성 확인, 로컬 오류 시 AI 미호출, I02 결과 결합 | `SimulationValidationHttpIT` |
| P06 실행 접수 | key 확인을 Plan·AI보다 먼저, I02 재검증은 트랜잭션 밖, 한 트랜잭션에 Plan 봉인·Simulation·최초 202 저장, UNIQUE 경쟁 처리 | `SimulationAdmissionHttpIT`, 다중 앱 E2E P |
| P07 상태 | 저장값 + steps 계산(확정/잠정 구분) + `poll_after_ms` | `SimulationStatusHttpIT`, `StepsCalculatorTest`, `SimulationWorkerUnsupportedIT`(UNSUPPORTED 표현) |
| P08 결과 | 저장된 결과 그대로, 409/422/500 구분 | `SimulationResultHttpIT` |
| DB worker | `FOR UPDATE SKIP LOCKED` claim, lease 30초, version 낙관적 갱신, 재시도 2/4/8/10초, deadline 180초, I03 재전송 금지 기본값, 결과 저장과 완료 전환을 한 트랜잭션으로, I04 `UNSUPPORTED` 종료(5D), lease·deadline 판정 DB 시계 통일(5D) | JDBC IT 121건, 단일 E2E R, 다중 E2E M·K·D·S |
| 장애 복구 | 앱 kill·재시작 후 lease 만료 뒤 재선점, ai_job_id 있으면 I04부터, 결과 저장 실패 시 재조회, DB 장애 후 재연결 | 단일 E2E R·H, 다중 E2E K·D·H |
| 배포 구성 | 멀티 스테이지 이미지(비 root, digest 고정), Compose(DB 비공개, 앱 127.0.0.1), Actuator readiness·liveness(관리 포트 8081 비공개), graceful shutdown | 단일 E2E 기본·H·G |

## 2-1. Phase 5D 변경 (2026-10-24)

| 수정 전 | 수정 후 |
|---|---|
| I04 `UNSUPPORTED`를 받아도 polling만 계속 → deadline 뒤 `FAILED AI_TIMEOUT`(원인 사라짐) | 즉시 Public `UNSUPPORTED` 종료. 소유자(version·lease)이고 DB 기준 deadline 전일 때만, 아니면 `FAILED AI_TIMEOUT`. 원인은 AI의 422 계열 코드만 저장(없으면 `error=null`), 실패 단계는 AI가 FAILED로 준 단계만. 결과 행 없음, 이후 polling 없음 |
| I03 직전 확인이 소유권만 봄 → 앱 시계가 DB보다 느리면 DB deadline 뒤에도 I03 전송 | I03 직전 lease 갱신에 DB 시계 `now() < deadline_at` 조건 |
| `updated_at`을 앱 시계 그대로 저장 → 느린 인스턴스에서 `updated_at < created_at` CHECK 위반, deadline 종료도 실패해 RUNNING에 남음 | 소유자 갱신 4종이 `updated_at`을 뒤로 돌리지 않음 |

바꾸지 않은 것: P04~P06, Idempotency·해시, Plan 정책, 결과 저장 구조, DB 스키마, worker 설정값(`i03-resend-allowed=false` 포함). 검증은 실제 PostgreSQL + Stub AI(`ScriptedAiClient`)로만 했다. 신규 테스트 15건(JUnit 1, JDBC 14)이고, 정책이 바뀌어 기대값을 바꾼 기존 테스트 2건(`AiStatusMapperTest.unsupportedAndInvalid`, `SimulationWorkerIT.unsupportedTerminates`)이 있다. 상세: [PHASE5D_HARDENING.md](PHASE5D_HARDENING.md).

## 3. 구조

```
backend/backend2/
  simulation/src/main/java/com/whatif/simulation/
    admission/    P06 (SimulationAdmissionService)
    validation/   P05, 공통 입력 처리(ScenarioPreparer), I02 호출(AiPrecheck), forecast_origin 정책
    structure/    P04
    status/       P07 (StepsCalculator, PollAfterPolicy)
    result/       P08
    worker/       DB worker (SimulationWorker → SimulationJobProcessor, AiStatusMapper, ResultSaver, PublicResultComposer)
    domain/       Public 상태·단계·dispatch_state 규칙(SimulationState, DispatchState, RetryBackoff)
    persistence/  Repository 인터페이스 + jdbc/ 구현
  simulation/run-jdbc-it.ps1   JDBC·HTTP 통합 테스트 러너(일회용 PostgreSQL)
  app/src/main/java/com/whatif/app/
    web/          컨트롤러 5개 + ValidationConfiguration(Bean 조립)
    worker/       WorkerConfiguration(whatif.worker.enabled=true일 때만)
  app/src/main/resources/application.yml, db/migration/b2/V2026101501{36,37,38}__*.sql
deploy/backend2/   Dockerfile, compose*.yml, *.ps1, db-drafts/, 문서
```

모듈 의존: `simulation` → B1 인터페이스(`common`, `scenario`, `facility`, `ai-client` API·DTO)만. `app` → `simulation` + `:wiring`(B1 Bean).

## 4. 로컬 실행 (Docker 없이 앱만)

JDK 21과 PostgreSQL 16이 필요하다. DB는 B1의 `backend/compose.local.yml`(localhost:5432)을 쓰거나 직접 준비한다.

```powershell
cd backend
$env:DB_URL='jdbc:postgresql://localhost:5432/whatif'; $env:DB_USER='whatif'; $env:DB_PASSWORD='<직접 입력>'
# 선택: MOCK worker 시험
$env:WHATIF_WORKER_ENABLED='true'; $env:WHATIF_DEMO_FORECAST_ORIGIN='2026-10-14'
.\gradlew.bat :app:bootRun
```

Flyway가 B1 2개 + B2 3개 마이그레이션을 적용한다. API 8080, Actuator 8081.

## 5. Docker Compose 실행

[README.md](README.md) "실행"을 따른다. 요약:

```powershell
cd deploy\backend2
copy .env.example .env        # DB_PASSWORD 직접 입력
docker compose up -d --build --wait
```

- 기본값은 **worker 꺼짐**이다. 이 상태로 P06을 하면 Simulation이 QUEUED에서 움직이지 않는다(worker가 없으면 deadline 처리도 하지 않는다). 시연에는 8장 설정이 필요하다.
- `docker compose down`은 볼륨(`whatif-b2-db`)을 남긴다. 데이터를 지우는 명령은 안내하지 않는다.

## 6. 테스트 실행

모두 저장소 루트의 Windows PowerShell 5.1 기준. Docker가 필요한 것은 일회용 컨테이너·볼륨만 만들고 끝나면 자기 것만 지운다.

| 테스트 | 명령 | 결과(실행일) |
|---|---|---|
| JUnit(B1+B2) | `cd backend; .\gradlew.bat clean build` | 376 통과, 실패 0 (2026-10-25, `feature/b1-api-error-codes`) |
| JDBC + 앱 HTTP 통합 | `powershell -NoProfile -ExecutionPolicy Bypass -File backend\backend2\simulation\run-jdbc-it.ps1` | JDBC 128 통과, HTTP 54 통과, SKIP 0 (2026-10-25) |
| OpenAPI 응답 검사 | 위 HTTP 시험이 `backend/backend2/app/build/contract-responses/`에 응답을 저장 → OpenAPI 3.0 스키마 검사기(`backend/docs/contract/requirements.txt`)로 검사 | 50건, 오류 0 (2026-10-24, 이후 다시 실행하지 않음) |
| DB 마이그레이션·제약 | `...\deploy\backend2\db-drafts\tests\run-db-tests.ps1` | 143 통과 (2026-10-24, 이후 다시 실행하지 않음) |
| 단일 앱 Compose E2E | `...\deploy\backend2\compose-e2e.ps1` | 66 통과 (2026-10-25) |
| 다중 앱 Compose E2E | `...\deploy\backend2\compose-multi-e2e.ps1` | 58 통과 (2026-10-24, 이후 다시 실행하지 않음) |

2026-10-24의 HTTP SKIP 2건(MOCK 고정 조건 밖 거절)은 B1 Fixture가 I02에서 MOCK 고정 조건을 판정하게 된 뒤(B1 f3a0cd3 계열) 실제로 실행되어 통과한다. 현재 SKIP은 없다.

## 7. 환경변수

| 변수 | 기본값 | 소유 | 설명 |
|---|---|---|---|
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | localhost / `whatif` / 없음 | B2 | DB 접속. 비밀번호 기본값 없음 |
| `WHATIF_DATA_MODE` | `MOCK` | B1 | Compose는 MOCK 고정 |
| `WHATIF_DEMO_FORECAST_ORIGIN` | 비움 | B2 | MOCK에서만 허용(REAL이면 기동 실패). Fixture 결과는 `2026-10-14` 기준 |
| `WHATIF_WORKER_ENABLED` | `false` | B2 | worker on/off |
| `WHATIF_WORKER_TICK`, `WHATIF_WORKER_MAX_CONCURRENT_JOBS` | `2s`, `4` | B2 | 그 밖의 `whatif.worker.*`(lease 30s, poll-interval 2s, retry 2s~10s, `i03-resend-allowed=false`)는 `application.yml`. 환경변수로도 덮어쓸 수 있으나 `i03-resend-allowed`는 바꾸지 않는다(AI_ACCEPTANCE_TESTS 4장) |
| `MANAGEMENT_PORT` | `8081` | B2 | Actuator 포트 |
| `WHATIF_CORS_ALLOWED_ORIGINS` | 비움(교차 출처 거절) | B1 | FRONTEND_INTEGRATION 10장 |
| `AI_BASE_URL`, `AI_INTERNAL_API_KEY` | `http://localhost:8000`, 비움 | B1 | B1 `facility.yml`에 키만 정의됨. 현재 B1Beans가 읽지 않음(항상 Fixture). Compose에는 아직 넣지 않았다 |
| `JAVA_OPTS` | 비움 | B2 | JVM 옵션 |
| `APP_PORT` (Compose) | `8080` | B2 | 127.0.0.1에만 공개 |

## 8. B1 연동 지점

B2는 B1 인터페이스 타입으로만 주입받는다. B1이 `B1Beans`의 구현을 바꾸면 B2 코드는 바뀌지 않는 구조다.

| B1 부품 | B2가 기대하는 입력 → 출력 | 현재 상태 | B1 남은 일 | 연결 뒤 실행할 시험 | 불일치 시 수정 담당 |
|---|---|---|---|---|---|
| `ScenarioValidator` (+`ScenarioInput`, `NormalizedScenario`) | ScenarioInput → 정규화 Scenario + 형식 오류(400)·업무 오류·경고·운영일. `toJsonTree()`가 해시·저장·I02/I03 요청의 원본 | `BasicScenarioValidator`(stub이지만 정규화·검증 동작) | 시설 휴관일 반영 등 남은 규칙 | P05/P06 HTTP IT, E2E | 규칙은 B1, 호출 순서·HTTP 상태는 B2 |
| `FacilityCatalogGateway` | facility_id → `FacilitySnapshot`(8개 표시 필드 + supported) 또는 없음(404) | In-memory, `FAC_DEMO_001`만 | JPA 시설 테이블 | P05/P06 404·422, P08 `plan.facility` | B1 |
| `ApiException`/`ApiErrorCode`/`ApiExceptionHandler`, `RequestIdFilter` | B2가 던진 ApiException → ApiError 본문 + request_id | 구현됨. Spring 기본 오류도 ApiError(404 `ROUTE_NOT_FOUND`·405 `METHOD_NOT_ALLOWED`(Allow 유지)·406 `NOT_ACCEPTABLE`·415 `UNSUPPORTED_MEDIA_TYPE`, CONTRACT 8장, B1 7ff3a02·`SpringErrorMappingTest`) | 없음 | HTTP IT 전체 | B1(오류 형식), B2(던지는 코드) |
| `CanonicalHasher` | JSON 트리 → canonical JSON, SHA-256 소문자 hex | 구현됨 | 형식 확정 시 반영(O-08) | P06 재전송·충돌 IT, 다중 E2E P | B1 |
| `InternalAiClient` | I01~I05·H01. 실패는 `AiClientException(code, aiCode, retryable)`. I03는 자동 재시도 금지, 없는 Job은 aiCode `AI_JOB_NOT_FOUND`, I05 미완료는 `RESULT_NOT_READY`. **I04 `UNSUPPORTED`는 예외가 아니라 `JobStatus(status="UNSUPPORTED", steps, error)` 응답으로**(연결 실패·timeout·5xx만 예외) | `FixtureInternalAiClient`(기본, MOCK 고정 조건 판정 포함)와 `HttpInternalAiClient`(B1 2111a18). `whatif.ai.client`(`WHATIF_AI_CLIENT`) = `fixture`(기본) \| `http`, http는 `AI_BASE_URL`·`AI_INTERNAL_API_KEY` 필요 | 실제 AI v1.3 서버와의 연동 시험. `deploy/backend2/compose.yml`은 아직 이 변수들을 넘기지 않아 Compose는 Fixture로 돈다 | AI_ACCEPTANCE_TESTS B 단계 전체 | 클라이언트·오류 매핑은 B1, worker 판단은 B2 |
| `AiResultValidator` | `ExpectedRun`(접수 때 저장한 값) + I05 결과 → 위반 목록. 위반 있으면 B2가 FAILED `AI_RESPONSE_INVALID` | `EnvelopeAiResultValidator`(겉모양만) | 주차·합계·변화율·구간·REAL 규칙 | ACCEPTANCE E14·E14a~d, AT-B-8 | B1 |

## 9. AI 연동 지점

Spring은 B1 `InternalAiClient`를 통해서만 AI를 부른다. B2 쪽 호출 시점과 처리는 다음과 같다.

| 호출 | B2 위치 | 시점·처리 |
|---|---|---|
| I01 | `StructureService` | P04 요청 중. 실패 → 502/504, 아무것도 저장 안 함 |
| I02 | `AiPrecheck` | P05 요청 중, P06 접수 직전(트랜잭션 밖). 실패 → 502/504, Simulation 안 만듦 |
| I03 | `SimulationJobProcessor.dispatch` | worker 첫 claim에서 한 번. 보내기 직전에 소유권과 DB 기준 deadline을 확인(5D). 응답의 ai_job_id를 바로 저장. 재전송은 `i03-resend-allowed=false`라 하지 않음 |
| I04 | `SimulationJobProcessor.poll` | 2초 간격. 일시 장애는 deadline 안에서 재시도. `UNSUPPORTED`는 즉시 Public `UNSUPPORTED` 종료([5D 잠정], O-02·O-06) |
| I05 | `SimulationJobProcessor.fetchAndSaveResult` | I04 완료 뒤. 검증·조합은 트랜잭션 밖, 저장만 한 트랜잭션 |
| H01 | 없음 | B2는 호출하지 않는다. 필요하면 B1/AI가 Compose healthcheck 방식과 함께 정한다 |

실제 AI 연동 수용 시험과 시작 조건은 [AI_ACCEPTANCE_TESTS.md](AI_ACCEPTANCE_TESTS.md), [INTEGRATION_BLOCKERS.md](INTEGRATION_BLOCKERS.md) 3장.

## 10. 알려진 제한사항

**통합·검증 제한 (2026-10-24 기준, 모두 미해결)**

1. **B1 `HttpInternalAiClient`는 구현됐지만 실제 AI와 시험하지 않았다.** `B1Beans`가 `whatif.ai.client`(`fixture` 기본 | `http`)로 고르고, http는 `AI_BASE_URL`·`AI_INTERNAL_API_KEY`를 쓴다(빈 키는 기동 실패). B2 시험(JDBC·HTTP IT, Compose E2E)은 모두 Fixture 또는 B2 테스트 전용 ScriptedAiClient 기준이다. `deploy/backend2/compose.yml`에는 이 변수들이 아직 없다(INTEGRATION_BLOCKERS X1의 남은 부분).
2. **AI v1.3 서버 미연동.** `ai/api`는 예전 v1 Mock이고 v1.3 경로는 404였다(X2). 실제 AI·REAL 모드 시험 없음. Phase 5D UNSUPPORTED 처리도 Stub AI로만 검증했다.
3. **I03 멱등성 실서버 검증 전.** 그래서 `i03-resend-allowed=false`를 유지한다. I03 응답이 유실되면 재전송하지 않고 deadline 뒤 `FAILED AI_TIMEOUT`(설계된 동작). 외부 호출의 exactly-once는 B2만으로 보장할 수 없다(AI_ACCEPTANCE_TESTS 2장).
4. **UNSUPPORTED 원인은 허용 목록 4개만(1.3.1 O-02).** `UNSUPPORTED_FACILITY`, `OUT_OF_SUPPORTED_RANGE`, `UNSUPPORTED_MOCK_SCENARIO`, `UNSUPPORTED_TARGET_WEEK`(계약 6장 Core 결과 범위 항목)만 UNSUPPORTED로 저장한다. 원인이 없거나 목록 밖(INVALID_SCENARIO·UNCONFIRMED_ATTRIBUTES 포함)이면 코드를 만들지 않고 FAILED + `AI_RESPONSE_INVALID`다(AI 코드는 WARN 로그에만). failed_step은 AI가 준 단계, 없으면 PREDICT다. 정상·비정상 UNSUPPORTED 모두 소유자이고 DB 시계로 deadline 전일 때만 종료하며(`finishUnsupported`·`failBeforeDeadline`), deadline 뒤 도착하면 FAILED + `AI_TIMEOUT`이다.
5. **1.3.1 이전 원인 없는 UNSUPPORTED 행은 조회 시 변환한다(O-05 기존 행).** DB 행은 그대로 두고, P07은 FAILED + `AI_RESPONSE_INVALID`(failed_step은 저장값과 관계없이 PREDICT), P08은 500 `SIMULATION_FAILED`로 응답한다. 정상 UNSUPPORTED의 P08 422 `error.code`는 P07 `status.error.code`와 같다(기본값 없음).
6. **`created_at`·`deadline_at`은 P06 접수 시 앱 시계로 만든다.** 판정(lease·deadline)은 모두 DB 시계라 중복 I03나 판정 불일치는 없지만, 앱·DB 시계 차이만큼 180초 구간과 표시 시각이 밀린다. P06 로직을 바꾸지 않으려고 그대로 두었다. 서버에서는 NTP 동기화가 필요하다.
7. **(해소) HTTP 통합 시험 SKIP 없음.** 예전 SKIP 2건(`SimulationAdmissionHttpIT`, `SimulationValidationHttpIT`의 MOCK 고정 조건 밖 거절)은 B1 Fixture가 MOCK 고정 조건을 판정하게 되어(f3a0cd3) 실제로 실행되고 통과한다.
8. **AWS 실제 배포 미검증.** 로컬 Docker Compose(단일·다중 앱)만 검증했다. 다중 호스트 시계 차이는 `Clock.offset` 테스트로만 흉내 냈다(13장).

그 밖에 AI 결과 검증이 겉모양 수준이라 잘못된 결과가 COMPLETED로 공개될 수 있다(B1 `AiResultValidator`, X4).

**B2 코드 감사 P2 (기록만 함)**

1. ~~시계 기준 혼용~~ → Phase 5D에서 해결(lease·deadline 판정 DB 시계, I03 직전 DB deadline 확인, `updated_at` 역행 방지). 남은 부분은 위 6번.
2. DB 장애 중 worker가 tick(2초)마다 claim 실패 경고를 스택트레이스와 함께 남긴다(로그 양 증가). 장애 처리 자체는 E2E에서 확인됨.
3. HikariCP 기본값(풀 10, 연결 대기 30초)을 그대로 쓴다. DB 장애 중 API 요청은 최대 30초 기다린 뒤 500이 된다.
4. `domain/plan/Plan` 도메인 클래스와 일부 메서드(`SimulationRepository.findByPlanId`, `DispatchState.requireConsistentWith` 등)는 테스트에서만 쓰인다. 서비스는 `PlanRow`를 직접 다룬다. 동작 영향은 없다.
5. Compose의 컨테이너 로그는 Docker 기본(json-file, 회전 없음)이다. 장시간 서버에서는 로그 회전 설정이 필요하다(13장).
6. JVM 메모리 옵션을 지정하지 않았다(컨테이너 메모리의 기본 비율 사용). 서버 사양이 정해지면 `JAVA_OPTS`로 정한다.

**B2에서 더 고칠 필요가 없는 부분:** 큐·lease·version 소유권, 시계 판정 기준, UNSUPPORTED·FAILED·deadline 종료 전이, 결과 저장 원자성, P07/P08 상태 코드 매핑. 다른 팀 구현 뒤에는 재검증만 한다(PHASE5D_HARDENING 6장).

## 11. CONTRACT 1.3.1 결정 대기

[CONTRACT_OPEN_ITEMS.md](CONTRACT_OPEN_ITEMS.md)의 O-01~O-13. O-02·O-05·O-06(UNSUPPORTED)은 Phase 5D에서 B2가 정한 **잠정 정책**(`[5D 잠정]`)으로 동작한다. B2 코드에서 바꿀 곳은 `StepsCalculator`, `PollAfterPolicy`, `AiStatusMapper`/`SimulationJobProcessor`(UNSUPPORTED), `SimulationResultQueryService`(P08 코드), `application.yml`(`i03-resend-allowed`)로 모여 있다. 결정 전에는 잠정 규칙을 유지한다.

## 12. 최종 시연 전 확인사항

MOCK(Fixture) 시연 기준:

- [ ] `.env`: `DB_PASSWORD` 입력, `WHATIF_WORKER_ENABLED=true`, `WHATIF_DEMO_FORECAST_ORIGIN=2026-10-14`(비우면 Fixture 결과의 기준일과 달라 FAILED가 정상).
- [ ] Frontend origin을 `WHATIF_CORS_ALLOWED_ORIGINS`에 넣고 브라우저에서 preflight 확인.
- [ ] `docker compose up -d --build --wait` 후 `docker compose ps`가 healthy.
- [ ] 시연 입력은 `examples/06` 조건(FAC_DEMO_001, 2026-11-16~29, SAT·SUN, 14:00~20:00). 다른 조건은 계약상 예측 불가다.
- [ ] P06 → P07 COMPLETED → P08: Before 17200 → After 19900, +2700, +15.7%.
- [ ] 화면에 MOCK 배너, 금지 문구 없음(FRONTEND_INTEGRATION 6장).
- [ ] 시연 직전 `compose-e2e.ps1` 한 번 통과(일회용 프로젝트라 시연 DB를 건드리지 않는다).
- [ ] 이전 시연 데이터가 남아 있어도 된다(ID가 매번 새로 발급됨). 지우려면 사용자가 직접 판단한다.

실제 AI 시연은 INTEGRATION_BLOCKERS 3장의 최소 조건이 모두 충족된 뒤에만 한다.

## 13. AWS 서버로 옮길 때 (참고, 배포하지 않음)

현재 Compose는 로컬 MOCK 통합용이다. 서버로 옮길 때 확인할 것:

| 항목 | 현재 | 서버에서 |
|---|---|---|
| 이미지 | 로컬 빌드(`whatif-b2-app:local`) | CI에서 빌드해 레지스트리(예: ECR)에 태그로 올리고 서버는 pull만 |
| DB | Compose 안 PostgreSQL + named volume | 관리형 PostgreSQL 16(RDS 등) 권장. `DB_URL`만 바꾸면 Flyway가 스키마를 만든다. 백업·보존 정책 별도 |
| 비밀번호·키 | `.env` | 비밀 저장소(SSM Parameter Store, Secrets Manager 등)에서 환경변수로 주입. 이미지·저장소에 넣지 않는다 |
| 포트 | 8080은 127.0.0.1, 8081 비공개 | 8080은 리버스 프록시/로드밸런서 뒤에만. 8081은 헬스체크용 내부 접근만. 5432·AI 포트 외부 비공개(CONTRACT 8장) |
| Health | Docker readiness | 로드밸런서 → readiness, 오케스트레이터 재시작 → liveness |
| 종료 | SIGTERM → graceful 20초 + worker 정리 최대 30초 | 플랫폼 종료 대기 60초 이상 |
| 다중 인스턴스 | 2개까지 E2E 확인 | 같은 DB로 여러 대 가능(SKIP LOCKED·lease·version). worker를 모두 켜도 된다 |
| 로그 | json-file, 회전 없음 | 로그 회전 또는 중앙 수집(CloudWatch 등). 로그에 비밀번호 없음은 다중 E2E L로 확인 |
| 접근 제한 | 없음(로컬) | CONTRACT 8장: 공통 데모 접근키 또는 프록시 접근 제한, CORS는 승인 origin만 |
| 시간대 | 컨테이너 UTC, 앱이 Asia/Seoul로 계산 | 서버·DB 시계 NTP 동기화(10장 6번) |
| AI | 없음(Fixture) | AI 주소·키는 B1·AI 확정 후. 임의로 정하지 않는다 |
| `WHATIF_DEMO_FORECAST_ORIGIN` | MOCK 시연용 | REAL에서는 비워야 한다(설정 시 기동 실패) |
