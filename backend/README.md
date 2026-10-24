# backend — What-if Culture+ Spring 백엔드 (v1.3)

한 Gradle 빌드, 한 Spring 앱이다. 폴더만 담당자별로 나눈다.

```
backend/
  settings.gradle, build.gradle   공유. 모듈 추가·버전 변경만, PR + 둘 다 리뷰
  compose.local.yml               공유. 로컬 PostgreSQL 16
  gradlew, gradle/                공유. Gradle 8.14.3 wrapper
  docs/                           공유. plan.md, 설계서, 계약 패키지
  CLAUDE.md                       Claude Code 작업 규칙
  backend1/                       B1만 수정
    common/      오류 코드, Issue, DataMode, 정규 JSON 해시
    facility/    P01~P03, FacilityCatalogGateway
    scenario/    ScenarioInput, 정규화·업무 검증기
    ai-client/   I01~I05·H01 클라이언트, AI 결과 검증기
    wiring/      B1 인터페이스 5개 Bean 조립, facility.yml, Flyway SQL(b1/), MOCK fixture
    tools/selfcheck/   Gradle 없이 도는 점검
  backend2/                       B2만 수정 (B2가 만들었다)
    simulation/  app/
```

배포 구성(Dockerfile, Compose, B2 인수인계 문서)은 저장소 루트의 `deploy/backend2/`에 있고 B2 소유다.

- `settings.gradle`은 `backend2/simulation`, `backend2/app` 폴더가 있을 때만 그 모듈을 포함한다. B2 폴더가 비어 있어도 B1 모듈은 혼자 빌드된다.
- 모듈 이름은 폴더와 상관없이 `:common`, `:facility`, `:scenario`, `:ai-client`, `:wiring`, `:simulation`, `:app`이다.
- main 보호 규칙은 GitHub Free 비공개 저장소라 걸 수 없다. main 직접 push 금지와 PR·CODEOWNERS 리뷰는 팀 약속이다.

## 1. 확인된 것과 확인 안 된 것

2026-10-24, main `478a22b`, JDK 21 기준으로 실제 실행한 결과다. `./gradlew clean build`와 셀프체크는 2026-10-25 main `06d5c4a` 위에서 다시 실행했다.

| 항목 | 상태 |
|---|---|
| `./gradlew projects` | 모듈 7개(B1 5 + B2 2) |
| `./gradlew clean build` | BUILD SUCCESSFUL. 단위 테스트 361개, 실패 0 (ai-client 115, common 2, facility 32, scenario 18, wiring 91, simulation 103, app 0) |
| `bash backend1/tools/selfcheck/run.sh` 19개 점검 | ALL PASS |
| `docs/contract/tests/check_contract.py` | PASS |
| `:app:bootRun` + 일회용 PostgreSQL 16 | 기동함. Flyway 5개(b1 2 + b2 3)가 버전 순으로 적용됨 |
| curl P01~P03 vs examples 01~03 | 차이 없음 |
| MOCK E2E P05 → P06 → P07 → P08 (stub) | COMPLETED까지 감. 그때 P05의 `inputs`·`warnings`가 examples/07과 달랐다(Fixture I02 빈 배열). `f3a0cd3`에서 Fixture I02를 고쳤고, 고친 뒤 E2E는 다시 안 돌렸다 |
| B2 통합 시험(`:simulation:jdbcIntegrationTest`, `:app:appIntegrationTest`) | B1은 실행 안 함. 기본 build에서 빠지고 일회용 DB가 필요하다 |

## 2. 로컬에서 할 수 있는 것

```
cd backend
./gradlew build                          # 7개 모듈 빌드·단위 테스트(DB 필요 없음)
bash backend1/tools/selfcheck/run.sh     # Gradle 없이 인터페이스·stub 점검
docker compose -f compose.local.yml up -d   # .env에 DB_PASSWORD 필요
```

- CORS 허용 origin은 기본값이 비어 있다(교차 출처 전부 거절). 로컬 프론트 개발 때만 환경변수로 연다: `WHATIF_CORS_ALLOWED_ORIGINS=http://localhost:5173` (여러 개는 쉼표 구분)

Spring 앱 실행(`./gradlew :app:bootRun`). 통합 확인은 일회용 DB로 한다(테스트·확인이 공유 DB를 더럽히지 않게).

```
docker run --rm -d --name whatif-int-test -e POSTGRES_DB=whatif_test -e POSTGRES_USER=whatif \
  -e POSTGRES_PASSWORD=test -p 127.0.0.1:55432:5432 postgres:16
DB_URL=jdbc:postgresql://localhost:55432/whatif_test DB_PASSWORD=test \
  WHATIF_WORKER_ENABLED=true WHATIF_DEMO_FORECAST_ORIGIN=2026-10-14 ./gradlew :app:bootRun
# 끝나면 앱 종료 후
docker stop whatif-int-test
```

- `WHATIF_WORKER_ENABLED`: B2 worker. 기본값 false라 켜지 않으면 P06 뒤 상태가 QUEUED에 머문다.
- `WHATIF_DEMO_FORECAST_ORIGIN`: MOCK 통합시험 전용 고정 기준일(CONTRACT 41행). REAL에서 설정하면 기동이 실패한다. 비우면 서울 오늘 날짜.
- 공개 API는 8080, Actuator health는 관리 포트 8081(`MANAGEMENT_PORT`).

## 3. 인터페이스 5개 (B2가 쓰는 계약)

| # | 인터페이스 | 메서드 | B2가 결과를 쓰는 방법 | 지금 Bean(stub) |
|---|---|---|---|---|
| 1 | `com.whatif.facility.api.FacilityCatalogGateway` | `Optional<FacilitySnapshot> findById(id)` | empty → 404 FACILITY_NOT_FOUND, supported=false → P05 valid=false / P06 422 UNSUPPORTED_FACILITY | InMemoryFacilityCatalogGateway (FAC_DEMO_001) |
| 2 | `com.whatif.scenario.api.ScenarioValidator` | `ValidationOutcome validate(ScenarioInput)` | formatErrors → 400, businessIssues → P05 200 valid=false / P06 422 INVALID_SCENARIO, warnings → 응답 warnings[] | BasicScenarioValidator |
| 3 | `com.whatif.common.hash.CanonicalHasher` | `canonicalJson(tree)`, `sha256Hex(tree)` | P06 Idempotency 요청 해시 | Sha256CanonicalHasher (실사용 가능) |
| 4 | `com.whatif.aiclient.api.InternalAiClient` | structure / validate / createJob / getJobStatus / getJobResult / health | 실패는 `AiClientException(code, aiCode, retryable)` | FixtureInternalAiClient (MOCK 고정, 기본). `WHATIF_AI_CLIENT=http`이면 HttpInternalAiClient |
| 5 | `com.whatif.aiclient.api.AiResultValidator` | `ResultCheck check(ExpectedRun, JobResult)` | 결과 저장 직전 호출. `!ok()` → FAILED + AI_RESPONSE_INVALID | EnvelopeAiResultValidator (1차) |

인터페이스 5개 밖의 B1 공개 API: `com.whatif.wiring.web.RequestIdFilter.current(HttpServletRequest)`. 현재 요청의 request_id를 돌려준다.
B2 컨트롤러(P04~P06)가 이 값을 AI 호출과 저장에 쓰므로 시그니처를 바꾸지 않는다.

## 4. B2 app이 맞추는 것

B1은 `backend2/`에 빈 폴더 표시(`.gitkeep`) 말고는 만들지 않았다. B2의 `backend2/app`, `backend2/simulation`이 아래를 맞춰 B1 부품이 붙는다.
2026-10-24 점검에서 B2 app은 아래 항목을 모두 따른다.

- 의존성: B1 모듈은 `implementation project(':wiring')` 하나로 인터페이스 5개와 Bean이 들어온다(B2 자기 모듈 `:simulation`은 별도). B1 구현 클래스(`*.stub.*`)는 main 코드에서 import하지 않는다.
- 스캔: `@SpringBootApplication(scanBasePackages = "com.whatif")`. B1Beans(`com.whatif.wiring`)가 여기서 등록된다.
- 설정: application.yml에 `spring.config.import: classpath:facility.yml` (B1 설정은 wiring 모듈 리소스에 있다).
- Flyway: `spring.flyway.locations: classpath:db/migration/b1,classpath:db/migration/b2`. B1 SQL은 wiring 모듈 리소스의 `db/migration/b1/`, B2 SQL은 `db/migration/b2/`.
  파일 이름 규칙(B1·B2 합의):
  - 이름은 `V{yyyyMMddHHmm}__{b1|b2}_{설명}.sql` (예: `V202610141344__b1_coverage_2025.sql`).
  - 버전은 중복될 수 없고, 새 파일 버전은 main에 있는 모든 마이그레이션보다 커야 한다.
  - 머지 직전 main을 받아 내 파일 버전이 더 작으면 현재 시각으로 rename한다.
  - 소유는 폴더(b1/, b2/)로 구분하고, app의 flyway.locations는 둘 다 읽는다.
  - B2 테이블은 B1 테이블에 FK를 걸지 않는다.
  - 공유 DB에 적용된 파일은 고치지 않는다. 바꿀 것은 새 파일로 추가한다.
- Boot 4에서 Flyway 자동설정은 `spring-boot-starter-flyway`가 필요하다. PostgreSQL은 `flyway-database-postgresql`도 함께.
- Jackson: `spring.jackson.property-naming-strategy: SNAKE_CASE`, 모르는 키 거절(`fail-on-unknown-properties: true`). 계약이 snake_case다.
- DB 접속: `DB_URL`, `DB_USER`, `DB_PASSWORD` 환경변수. compose.local.yml 기본값은 `jdbc:postgresql://localhost:5432/whatif`, 사용자 `whatif`.

## 5. 남은 TODO (B1)

- `EnvelopeAiResultValidator`: check_contract.py의 나머지 규칙 이식 + JUnit (plan.md 3주차).
- `HttpInternalAiClient` 4xx 매핑 확정(1.3.1 O-09~O-11 결정 대기, 지금은 가정 — `AiErrorMapper` 주석). 켜는 법: `WHATIF_AI_CLIENT=http`,
  `AI_BASE_URL`, `AI_INTERNAL_API_KEY`(비어 있으면 기동 실패). connect 2s / read 5s, I01만 30s.
- facility DB Gateway (4주차). JPA가 아니라 Spring JDBC(`JdbcClient`)로 만든다(B2와 같은 방식).
- CONTRACT 1장에 업무 코드 5개 추가: INVALID_DATE_RANGE, INVALID_TIME_RANGE, FREE_WITH_AMOUNT, UNDECIDED_WITH_AMOUNT, PAID_ALL_ZERO (3주차).
