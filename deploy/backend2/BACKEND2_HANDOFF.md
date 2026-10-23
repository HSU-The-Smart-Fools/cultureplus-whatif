# Backend2 인수인계

2026-10-24, 브랜치 `backend2/integration-readiness`(main `8a7e9ea` + 문서). 계약 기준은 `backend/docs/contract/` v1.3이다.
자세한 내용은 아래 링크 문서에 있고, 이 문서는 전체 지도와 시연 전 점검만 담는다.

| 문서 | 내용 |
|---|---|
| [README.md](README.md) | Docker Compose 실행, 환경변수, Healthcheck, E2E 스크립트 |
| [FRONTEND_INTEGRATION.md](FRONTEND_INTEGRATION.md) | Frontend용 P01~P08 연동 가이드 |
| [AI_ACCEPTANCE_TESTS.md](AI_ACCEPTANCE_TESTS.md) | 실제 AI 연동 수용 테스트, `i03-resend-allowed` 변경 조건 |
| [CONTRACT_OPEN_ITEMS.md](CONTRACT_OPEN_ITEMS.md) | CONTRACT 1.3.1 결정 대기 항목(O-01~O-13) |
| [INTEGRATION_BLOCKERS.md](INTEGRATION_BLOCKERS.md) | 팀 통합 차단 사항과 담당자별 완료 조건 |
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
| P05 사전 검증 | B1 정규화·업무 검증, 시설·Plan·속성 확인, 로컬 오류 시 AI 미호출, I02 결과 결합 | `SimulationValidationHttpIT` (SKIP 1건, 7장) |
| P06 실행 접수 | key 확인을 Plan·AI보다 먼저, I02 재검증은 트랜잭션 밖, 한 트랜잭션에 Plan 봉인·Simulation·최초 202 저장, UNIQUE 경쟁 처리 | `SimulationAdmissionHttpIT` (SKIP 1건), 다중 앱 E2E P |
| P07 상태 | 저장값 + steps 계산(확정/잠정 구분) + `poll_after_ms` | `SimulationStatusHttpIT`, `StepsCalculatorTest` |
| P08 결과 | 저장된 결과 그대로, 409/422/500 구분 | `SimulationResultHttpIT` |
| DB worker | `FOR UPDATE SKIP LOCKED` claim, lease 30초, version 낙관적 갱신, 재시도 2/4/8/10초, deadline 180초, I03 재전송 금지 기본값, 결과 저장과 완료 전환을 한 트랜잭션으로 | JDBC IT 107건, 단일 E2E R, 다중 E2E M·K·D·S |
| 장애 복구 | 앱 kill·재시작 후 lease 만료 뒤 재선점, ai_job_id 있으면 I04부터, 결과 저장 실패 시 재조회, DB 장애 후 재연결 | 단일 E2E R·H, 다중 E2E K·D·H |
| 배포 구성 | 멀티 스테이지 이미지(비 root, digest 고정), Compose(DB 비공개, 앱 127.0.0.1), Actuator readiness·liveness(관리 포트 8081 비공개), graceful shutdown | 단일 E2E 기본·H·G |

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

| 테스트 | 명령 | 2026-10-24 결과 |
|---|---|---|
| JUnit(B1+B2) | `cd backend; .\gradlew.bat clean build` | 248 통과 |
| JDBC + 앱 HTTP 통합 | `powershell -NoProfile -ExecutionPolicy Bypass -File backend\backend2\simulation\run-jdbc-it.ps1` | JDBC 107 통과, HTTP 51 통과·2 SKIP |
| OpenAPI 응답 검사 | 위 HTTP 시험이 `backend/backend2/app/build/contract-responses/`에 응답을 저장 → OpenAPI 3.0 스키마 검사기(`backend/docs/contract/requirements.txt`)로 검사 | 50건, 오류 0 |
| DB 마이그레이션·제약 | `...\deploy\backend2\db-drafts\tests\run-db-tests.ps1` | 143 통과 |
| 단일 앱 Compose E2E | `...\deploy\backend2\compose-e2e.ps1` | 66 통과 |
| 다중 앱 Compose E2E | `...\deploy\backend2\compose-multi-e2e.ps1` | 58 통과 |

SKIP 2건은 B1 Fixture가 MOCK 범위를 판정하지 않아서다(B1 완료 시 자동으로 실행된다). 지우거나 통과로 바꾸지 않는다.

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
| `ApiException`/`ApiErrorCode`/`ApiExceptionHandler`, `RequestIdFilter` | B2가 던진 ApiException → ApiError 본문 + request_id | 구현됨. Spring 기본 오류(404 경로·405·415) 본문은 미정(O-12) | 1.3.1 결정 후 반영 | HTTP IT 전체 | B1(오류 형식), B2(던지는 코드) |
| `CanonicalHasher` | JSON 트리 → canonical JSON, SHA-256 소문자 hex | 구현됨 | 형식 확정 시 반영(O-08) | P06 재전송·충돌 IT, 다중 E2E P | B1 |
| `InternalAiClient` | I01~I05·H01. 실패는 `AiClientException(code, aiCode, retryable)`. I03는 자동 재시도 금지, 없는 Job은 aiCode `AI_JOB_NOT_FOUND`, I05 미완료는 `RESULT_NOT_READY` | `FixtureInternalAiClient`만. **HTTP 클라이언트 없음** | `HttpInternalAiClient`, MOCK 범위 판정, `whatif.ai.client` 설정 연결 | AI_ACCEPTANCE_TESTS B 단계 전체, HTTP IT SKIP 2건 | 클라이언트·오류 매핑은 B1, worker 판단은 B2 |
| `AiResultValidator` | `ExpectedRun`(접수 때 저장한 값) + I05 결과 → 위반 목록. 위반 있으면 B2가 FAILED `AI_RESPONSE_INVALID` | `EnvelopeAiResultValidator`(겉모양만) | 주차·합계·변화율·구간·REAL 규칙 | ACCEPTANCE E14·E14a~d, AT-B-8 | B1 |

## 9. AI 연동 지점

Spring은 B1 `InternalAiClient`를 통해서만 AI를 부른다. B2 쪽 호출 시점과 처리는 다음과 같다.

| 호출 | B2 위치 | 시점·처리 |
|---|---|---|
| I01 | `StructureService` | P04 요청 중. 실패 → 502/504, 아무것도 저장 안 함 |
| I02 | `AiPrecheck` | P05 요청 중, P06 접수 직전(트랜잭션 밖). 실패 → 502/504, Simulation 안 만듦 |
| I03 | `SimulationJobProcessor.dispatch` | worker 첫 claim에서 한 번. 응답의 ai_job_id를 바로 저장. 재전송은 `i03-resend-allowed=false`라 하지 않음 |
| I04 | `SimulationJobProcessor.poll` | 2초 간격. 일시 장애는 deadline 안에서 재시도. UNSUPPORTED는 정책 미정이라 계속 조회(O-06) |
| I05 | `SimulationJobProcessor.fetchAndSaveResult` | I04 완료 뒤. 검증·조합은 트랜잭션 밖, 저장만 한 트랜잭션 |
| H01 | 없음 | B2는 호출하지 않는다. 필요하면 B1/AI가 Compose healthcheck 방식과 함께 정한다 |

실제 AI 연동 수용 시험과 시작 조건은 [AI_ACCEPTANCE_TESTS.md](AI_ACCEPTANCE_TESTS.md), [INTEGRATION_BLOCKERS.md](INTEGRATION_BLOCKERS.md) 3장.

## 10. 알려진 제한사항

**B1·AI·Frontend 쪽**

- 실제 AI 연동 없음(Fixture). REAL 모드는 시험하지 않았다.
- MOCK 범위 판정 없음 → 계약상 거절해야 할 MOCK 입력도 접수된다(HTTP IT SKIP 2건).
- AI 결과 검증이 겉모양 수준 → 잘못된 결과가 COMPLETED로 공개될 수 있다.
- I03 응답이 유실되면 재전송하지 않으므로 해당 작업은 deadline 뒤 `FAILED AI_TIMEOUT`(설계된 동작).

**B2 코드 감사에서 기록만 한 사항(P2)**

1. 시계 기준이 섞여 있다: deadline·lease 판정은 DB 시계, `updated_at`·`created_at`·worker의 1차 deadline 판단은 앱 시계. 앱과 DB 시계가 크게 어긋나면 표시 시각이 어긋나거나, deadline 직후 I03 한 번이 더 나갈 수 있다(상태는 DB 조건으로 결국 FAILED). 같은 호스트·NTP 환경에서는 문제 없음.
2. DB 장애 중 worker가 tick(2초)마다 claim 실패 경고를 스택트레이스와 함께 남긴다(로그 양 증가). 장애 처리 자체는 E2E에서 확인됨.
3. HikariCP 기본값(풀 10, 연결 대기 30초)을 그대로 쓴다. DB 장애 중 API 요청은 최대 30초 기다린 뒤 500이 된다.
4. `domain/plan/Plan` 도메인 클래스와 일부 메서드(`SimulationRepository.findByPlanId`, `DispatchState.requireConsistentWith` 등)는 테스트에서만 쓰인다. 서비스는 `PlanRow`를 직접 다룬다. 동작 영향은 없다.
5. Compose의 컨테이너 로그는 Docker 기본(json-file, 회전 없음)이다. 장시간 서버에서는 로그 회전 설정이 필요하다(11장).
6. JVM 메모리 옵션을 지정하지 않았다(컨테이너 메모리의 기본 비율 사용). 서버 사양이 정해지면 `JAVA_OPTS`로 정한다.

## 11. CONTRACT 1.3.1 결정 대기

[CONTRACT_OPEN_ITEMS.md](CONTRACT_OPEN_ITEMS.md)의 O-01~O-13. B2 코드에서 바꿀 곳은 `StepsCalculator`, `PollAfterPolicy`, `AiStatusMapper`/`SimulationJobProcessor`(UNSUPPORTED), `SimulationResultQueryService`(P08 코드), `application.yml`(`i03-resend-allowed`)로 모여 있다. 결정 전에는 잠정 규칙을 유지한다.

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
| 시간대 | 컨테이너 UTC, 앱이 Asia/Seoul로 계산 | 서버·DB 시계 NTP 동기화(10장 P2-1) |
| AI | 없음(Fixture) | AI 주소·키는 B1·AI 확정 후. 임의로 정하지 않는다 |
| `WHATIF_DEMO_FORECAST_ORIGIN` | MOCK 시연용 | REAL에서는 비워야 한다(설정 시 기동 실패) |
