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
  backend2/                       B2만 수정 (B2가 직접 만든다)
    simulation/  app/  deploy/ ...
```

- `settings.gradle`은 `backend2/simulation`, `backend2/app` 폴더가 있을 때만 그 모듈을 포함한다. B2 폴더가 비어 있어도 B1 모듈은 혼자 빌드된다.
- 모듈 이름은 폴더와 상관없이 `:common`, `:facility`, `:scenario`, `:ai-client`, `:wiring`, `:simulation`, `:app`이다.

## 1. 확인된 것과 확인 안 된 것

| 항목 | 상태 |
|---|---|
| B1 순수 Java 모듈 컴파일(JDK 21) | 확인함 |
| `bash backend1/tools/selfcheck/run.sh` 19개 점검 | 확인함, ALL PASS |
| settings.gradle 모듈 구성(B2 폴더 없음 → 5개, 있음 → 자동 포함) | 확인함 |
| `./gradlew build` 전체(의존성 다운로드 포함), wiring의 Spring·Jackson 3 컴파일 | **실행 안 함**. 작성 환경에서 Maven Central이 막혀 있었다 |

처음 받은 사람이 할 일: `./gradlew build` 실행. 깨지면 wiring/build.gradle의 `tools.jackson.core:jackson-databind` 좌표, B1Beans.java의 import부터 본다.

## 2. 로컬에서 할 수 있는 것

```
cd backend
./gradlew build                          # B1 모듈 빌드·테스트
bash backend1/tools/selfcheck/run.sh     # Gradle 없이 인터페이스·stub 점검
docker compose -f compose.local.yml up -d   # .env에 DB_PASSWORD 필요
```

- CORS 허용 origin은 기본값이 비어 있다(교차 출처 전부 거절). 로컬 프론트 개발 때만 환경변수로 연다: `WHATIF_CORS_ALLOWED_ORIGINS=http://localhost:5173` (여러 개는 쉼표 구분)

Spring 앱 실행(`./gradlew :app:bootRun`)은 B2가 `backend2/app`을 만든 뒤부터 가능하다. 그 전까지 B1은 JUnit과 셀프체크로 확인한다.

## 3. 인터페이스 5개 (B2가 쓰는 계약)

| # | 인터페이스 | 메서드 | B2가 결과를 쓰는 방법 | 지금 Bean(stub) |
|---|---|---|---|---|
| 1 | `com.whatif.facility.api.FacilityCatalogGateway` | `Optional<FacilitySnapshot> findById(id)` | empty → 404 FACILITY_NOT_FOUND, supported=false → P05 valid=false / P06 422 UNSUPPORTED_FACILITY | InMemoryFacilityCatalogGateway (FAC_DEMO_001) |
| 2 | `com.whatif.scenario.api.ScenarioValidator` | `ValidationOutcome validate(ScenarioInput)` | formatErrors → 400, businessIssues → P05 200 valid=false / P06 422 INVALID_SCENARIO, warnings → 응답 warnings[] | BasicScenarioValidator |
| 3 | `com.whatif.common.hash.CanonicalHasher` | `canonicalJson(tree)`, `sha256Hex(tree)` | P06 Idempotency 요청 해시 | Sha256CanonicalHasher (실사용 가능) |
| 4 | `com.whatif.aiclient.api.InternalAiClient` | structure / validate / createJob / getJobStatus / getJobResult / health | 실패는 `AiClientException(code, aiCode, retryable)` | FixtureInternalAiClient (MOCK 고정, 기본). `WHATIF_AI_CLIENT=http`이면 HttpInternalAiClient |
| 5 | `com.whatif.aiclient.api.AiResultValidator` | `ResultCheck check(ExpectedRun, JobResult)` | 결과 저장 직전 호출. `!ok()` → FAILED + AI_RESPONSE_INVALID | EnvelopeAiResultValidator (1차) |

## 4. B2가 app을 만들 때 맞춰야 할 것 (B1이 B2 폴더에 만들지 않은 것)

B1은 `backend2/` 안에 아무것도 만들지 않았다. B2가 `backend2/app`, `backend2/simulation`을 만들 때 아래만 맞추면 B1 부품이 붙는다.

- 의존성: `implementation project(':wiring')` 하나로 인터페이스 5개와 Bean이 들어온다. B1 구현 클래스(`*.stub.*`)는 import하지 않는다.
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
- facility JPA Gateway (4주차).
- CONTRACT 1장에 업무 코드 5개 추가: INVALID_DATE_RANGE, INVALID_TIME_RANGE, FREE_WITH_AMOUNT, UNDECIDED_WITH_AMOUNT, PAID_ALL_ZERO (3주차).
