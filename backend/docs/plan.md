# What-if Culture+ 백엔드 주차별 세부 실행 계획서

기준: 통합설계서 v1.3, 계약 패키지 v1.3, whatif-backend 골격

## 0. 이 문서를 읽는 법

백엔드 두 사람(B1·B2)이 6주 동안 무엇을 어떤 순서로 하는지 적은 실행 문서다. 날짜는 적지 않고 주차 순서만 정한다. 앞 주차의 체크를 통과해야 다음 주차로 넘어간다.

**읽는 순서**

- 1~4장은 기간 내내 적용된다. 첫 주에 두 사람 모두 읽는다.
- 5장에서 본인 담당 칸을 찾는다. 담당 칸에 적힌 "끝 기준"이 그 일의 완료 조건이다.
- 6장은 막혔을 때 먼저 본다. 2시간 넘게 막히면 바로 팀 채팅방에 올린다.
- 과거 관측 자료(학습·Historical Profile·coverage·Analog)는 2025-01-01~2025-12-31 범위만 쓴다. 2024 이전·2026 자료는 가정하지 않는다. 기획 프로그램의 start_date/end_date(미래 날짜)에는 이 제한이 없다.
- 실제 수령·검수 여부는 AI/Data 확인 사항이므로 MOCK에서는 coverage를 null + reason_code(MOCK_HAS_NO_REAL_COVERAGE)로 둔다(CONTRACT 7장, examples/03).

**기간을 네 덩어리로 보면**

| 주차 | 이 기간이 끝나면 할 수 있게 되는 것 |
| --- | --- |
| 1주차 | 두 사람 PC에서 같은 골격이 빌드되고, 앱이 뜨고, DB에 테이블이 생긴다 |
| 2~3주차 | B1 부품(시설 API·검증기·해시·결과 검증기)이 fixture 기준으로 완성되고, B2는 stub으로 접수 흐름을 만든다 |
| 4~5주차 | 실제 AI 서버와 연결하고 stub을 실제 구현으로 바꿔 MOCK E2E가 처음부터 끝까지 돈다 |
| 6주차 | AWS Lightsail에 배포하고 REAL 전환 조건을 정리한다 |

기준 문서는 통합설계서 v1.3, 계약 패키지 v1.3(openapi·examples·CONTRACT.md), whatif-backend 골격이다. 셋이 다르면 openapi를 먼저 고치고 나머지를 맞춘다.

## 1. 우리가 만들 것 — 전체 흐름

기획자가 시설을 고르고 프로그램 조건을 넣으면, Spring이 입력을 검증하고 FastAPI(AI)에 예측을 맡긴 뒤 주차별 Before/After 결과를 저장해 보여 준다. 백엔드는 한 Spring 앱 안의 Gradle 모듈 7개다. 폴더는 담당자별로 backend/backend1/, backend/backend2/로 나눈다. B1은 상태 없는 부품과 외부 연결을, B2는 상태를 가진 실행 흐름을 맡는다(약 50:50).

| 단계 | API | 하는 일 | 담당 |
| --- | --- | --- | --- |
| 1 | P01~P03 | 옵션·시설 목록·시설 상세를 돌려준다 | B1 |
| 2 | P04 (선택) | 원문 입력을 DRAFT Plan으로 저장하고 AI 구조화 후보(I01)를 받는다 | B2 (I01 클라이언트는 B1) |
| 3 | P05 | 실행 전 검증. 형식 오류 400, 업무 오류는 200 valid=false | B2 흐름 + B1 검증기 |
| 4 | P06 | 접수. Idempotency-Key로 중복을 막고 simulation을 만든다 | B2 + B1 해시 |
| 5 | (worker) | DB worker가 AI에 Job을 넣고(I03) 상태(I04)·결과(I05)를 가져온다 | B2 + B1 AI 클라이언트 |
| 6 | (저장) | 결과를 검증하고 저장한 뒤에만 COMPLETED로 공개한다 | B2 + B1 결과 검증기 |
| 7 | P07·P08 | 상태 조회와 결과 조회 | B2 |
| 전체 | 배포 | Docker Compose로 AWS Lightsail에 올린다 | B2 |

| 담당 | 모듈 | 끝까지 만지는 파일 |
| --- | --- | --- |
| B1 | common, facility, scenario, ai-client, wiring | backend/backend1/ 아래 전부(B1Beans.java, facility.yml, Flyway SQL(b1/)은 wiring 모듈 안) |
| B2 | simulation, app | backend/backend2/ 아래 전부(simulation/, app/, Flyway SQL(b2/))와 루트 deploy/backend2/ |
| 공유 | — | backend/settings.gradle, build.gradle, compose.local.yml, docs/. PR로만 바꾸고 둘 다 리뷰 |

B2는 B1 모듈을 인터페이스 5개로만 쓴다: FacilityCatalogGateway, ScenarioValidator, CanonicalHasher, InternalAiClient, AiResultValidator. 의존은 simulation → B1 인터페이스 한 방향뿐이다.

## 2. 어디서 무엇을 하나

코드는 IntelliJ에서 쓰고, 실행·빌드는 터미널에서, DB 확인은 psql에서 한다. 테이블은 Flyway SQL 파일로만 만든다. DB에 직접 CREATE를 치면 두 사람 DB가 달라진다.

| 프로그램 | 여는 때 | 여기서 하는 일 |
| --- | --- | --- |
| IntelliJ IDEA | 1주차부터 매일 | Java 코드, build.gradle, yml, Flyway SQL 작성. JUnit 실행 |
| 터미널 (macOS 터미널 / Windows PowerShell·Git Bash) | 매번 작업 시작·종료 | `./gradlew build`, `./gradlew :app:bootRun`, git pull/push, 셀프체크 |
| Docker Desktop | 1주차부터 | 로컬 PostgreSQL 16 컨테이너 실행(compose.local.yml) |
| psql (docker exec) | 테이블을 바꿀 때마다 | `\dt`, SELECT로 테이블·데이터가 실제로 들어갔는지 확인 |
| curl 또는 Postman | 2주차부터 | API 요청을 보내고 응답을 examples JSON과 비교 |
| 계약 패키지 v1.3 | API를 만들 때마다 | openapi_v1.3.yaml(필드·상태코드), examples(정답 JSON), CONTRACT.md(규칙) |
| github.com | 매일 | pull/push, Pull Request 리뷰와 합치기 |
| AWS Lightsail 콘솔 | 6주차 | 서버 생성, 방화벽(공개 포트), Compose 배포 |

## 3. 개발 환경 세팅 (1주차, B1·B2 공통)

위에서부터 순서대로 따라 한다. 두 사람의 환경이 같아야 서로의 코드가 돈다. Gradle은 따로 설치하지 않는다. 저장소의 gradlew가 8.14.3을 내려받는다.

### 3-1. JDK 21

- JDK 21(Temurin 21 LTS 또는 Homebrew openjdk@21)을 설치한다. 두 사람 모두 21 계열을 쓴다.

```
java -version
# openjdk version "21.x" 가 나오면 성공
```

### 3-2. IntelliJ IDEA

- Community 판으로 충분하다. File → Open → 저장소의 backend/settings.gradle → Open as Project.
- 설정(macOS ⌘ + ,) → 빌드, 실행, 배포 → 빌드 도구 → Gradle → Gradle JVM을 21(JAVA_HOME)로 맞춘다.
- 프로젝트 구조(⌘ + ;) → SDK 21, 언어 수준 21. 왼쪽에 모듈이 보이면 성공이다(B2 폴더가 생기기 전에는 B1 모듈 5개, 이후 7개).

### 3-3. Docker Desktop

```
docker version
# Client와 Server 항목이 둘 다 나오면 성공
```

### 3-4. Git과 셀프체크 도구

- Git을 설치하고 GitHub에 로그인한다. Windows는 Git Bash가 같이 깔린다.
- python3는 셀프체크(backend1/tools/selfcheck/run.sh)에만 쓴다.

### 3-5. 저장소 받기

```
git clone https://github.com/HSU-The-Smart-Fools/cultureplus-whatif.git
cd cultureplus-whatif/backend
```

### 3-6. .env 파일 만들기

DB 비밀번호는 사람마다 다르고 GitHub에 올리면 안 된다. backend/ 폴더(compose.local.yml이 있는 곳)에 .env를 만들고 한 줄만 넣는다.

```
DB_PASSWORD=본인이_정한_값
```

- `git check-ignore -v .env`에 출력이 나와야 GitHub에 안 올라간다. 비어 있으면 .gitignore에 `.env`를 추가한다.
- .env는 Docker만 읽는다. bootRun에는 환경변수로 직접 넘긴다(3-7).

### 3-7. DB 띄우고 빌드·실행해 보기

macOS / Linux:

```
docker compose -f compose.local.yml up -d
./gradlew build
bash backend1/tools/selfcheck/run.sh
DB_PASSWORD=본인값 ./gradlew :app:bootRun
```

Windows PowerShell:

```
docker compose -f compose.local.yml up -d
.\gradlew build
bash backend1/tools/selfcheck/run.sh
$env:DB_PASSWORD="본인값"; .\gradlew :app:bootRun
```

- bootRun은 B2 app이 있어 지금 된다. P06 이후 worker까지 돌리려면 `WHATIF_WORKER_ENABLED=true`, MOCK 고정 기준일은 `WHATIF_DEMO_FORECAST_ORIGIN=2026-10-14`(README 2장).
- 로그에 `Successfully applied N migrations`(2026-10-24 기준 B1 2 + B2 3 = 5개)와 `Started WhatIfApplication`이 나오면 성공이다.
- 테이블 확인: `docker exec -it <컨테이너이름> psql -U whatif -d whatif -c "\dt"` → facility_master, facility_event_map, plan, simulation, simulation_result, flyway_schema_history가 보인다.
- 전체 Gradle 빌드는 2026-10-24에 통과를 확인했다. 깨지면 아래 세 곳부터 본다: backend1/wiring의 Jackson 3 의존성(tools.jackson.core:jackson-databind)과 B1Beans.java import, Spring Boot 4.1.1 버전 해석, (B2 app이 생긴 뒤) application.yml의 spring.jackson.* 속성 이름.

### 3-8. 폴더 구조

```
backend/
  settings.gradle, build.gradle   공유. 모듈 목록·공통 설정 (PR + 둘 다 리뷰)
  compose.local.yml               공유. 로컬 PostgreSQL
  docs/                           공유. plan.md, 설계서, 계약 패키지
  CLAUDE.md                       Claude Code 작업 규칙
  backend1/                       B1만 수정
    common/      오류 코드, request_id, CORS, 정규 JSON 해시
    facility/    P01~P03, FacilityCatalogGateway
    scenario/    ScenarioInput, 정규화·검증기
    ai-client/   I01~I05·H01 클라이언트, AI 결과 검증기
    wiring/      B1Beans.java(인터페이스 5개 Bean 조립), facility.yml,
                 resources/db/migration/b1/V{yyyyMMddHHmm}__b1_*.sql
    tools/selfcheck/   Gradle 없이 도는 점검
  backend2/                       B2만 수정 (B2가 만든다)
    simulation/  P04~P08, Idempotency, worker, 상태 전이
    app/         실행 진입점, application.yml,
                 resources/db/migration/b2/V{yyyyMMddHHmm}__b2_*.sql
deploy/backend2/   (저장소 루트, B2) Dockerfile, Compose, 인수인계 문서
```

## 4. 협업 규칙

main에 직접 push하지 않는다. 각자 브랜치에서 작업하고 Pull Request로 합친다. CODEOWNERS가 모듈 주인을 리뷰어로 자동 지정한다. GitHub Free 비공개 저장소라 main 보호 규칙을 걸 수 없으므로 이 규칙과 리뷰는 팀 약속으로 지킨다.

```
git pull
git checkout -b feature/b1-facility-api
# 작업 후
git add .
git commit -m "feat(facility): P01~P03 컨트롤러"
git push origin feature/b1-facility-api
```

- 브랜치 이름은 `feature/b1-기능`, `feature/b2-기능` 형식으로 쓴다.
- B1은 backend1/만, B2는 backend2/만 고친다. 상대 폴더를 고쳐야 하면 그 사람에게 말한다. 공유 파일은 PR로만 바꾼다.
- B2는 B1 구현 클래스(`*.stub.*`, `*Impl`)를 import하지 않는다. 인터페이스 타입으로만 주입받는다.
- B2의 app은 `project(':wiring')` 하나만 의존한다. B1이 구현을 바꿀 때는 backend1/wiring/B1Beans.java 하나만 고친다. B2 코드는 바뀌지 않는다.
- Flyway 파일 이름은 `V{yyyyMMddHHmm}__{b1|b2}_{설명}.sql`이다. 새 파일 버전은 main의 모든 마이그레이션보다 커야 하고, 머지 직전 더 작으면 현재 시각으로 rename한다(README 4장). 이미 적용된 SQL 파일은 고치지 않고 새 버전 파일을 추가한다.
- 계약(필드·Enum·오류 코드)이 바뀌면 openapi를 먼저 고치고, Word·examples·코드를 같은 PR에서 맞춘다.
- 비밀번호·내부 API 키는 환경변수로만 넣는다. 코드·yml·커밋 메시지에 값을 적지 않는다.
- 매일 작업 시작 전에 git pull 한다. 안 하면 충돌이 쌓인다.

## 5. 주차별 상세 계획

각 주차는 목표, 담당별 할 일, 주간 체크로 구성된다. 주간 체크를 통과해야 다음 주차로 넘어간다. 자기 일을 일찍 끝내면 다음 주차 것을 미리 시작해도 된다.

| 주차 | 이번 주에 끝나는 것 |
| --- | --- |
| 1 | 개발 환경 세팅과 협업 규칙 |
| 2 | 공통 오류 형식, 시설 API(P01~P03), 사전 검증(P05) |
| 3 | 결과 검증기 완성, 접수와 worker(P06~P08, stub 사용) |
| 4 | 실제 AI 서버 연결과 실패 처리 |
| 5 | stub을 실제 구현으로 교체, MOCK E2E |
| 6 | AWS Lightsail 배포와 REAL 전환 준비 |

### 1주차 — 개발 환경 세팅과 협업 규칙

**이번 주 목표: 두 사람 모두 자기 PC에서 골격을 빌드하고 앱을 띄운다.**

이번 주 작업 장소: 웹 브라우저(설치 파일) · 터미널 · IntelliJ · Docker Desktop · github.com

| 담당 | 어디서 | 구체적으로 할 일 | 이렇게 되면 끝난 것이다 |
| --- | --- | --- | --- |
| 전원 | 브라우저 → 터미널 | 3-1~3-4를 따라 JDK 21, IntelliJ, Docker, Git을 설치한다 | `java -version`이 21.x, `docker version`에 Server가 나온다 |
| B1 | github.com | 팀 저장소 backend/에 공유 파일과 backend1/을 첫 커밋으로 올린다. backend2/는 비워 둔다 | B2가 clone해서 `./gradlew build`가 된다 |
| B2 | backend2/app | 실행 진입점(@SpringBootApplication, scanBasePackages = "com.whatif")과 application.yml을 만든다. 맞출 항목은 backend/README.md 4장 | `./gradlew :app:bootRun`으로 앱이 뜬다 |
| B1 | github.com | CODEOWNERS의 @backend1/@backend2를 실제 아이디로 바꾼다. main 보호는 GitHub Free 비공개 저장소라 걸 수 없다(팀 약속으로 대신) | PR에 리뷰어가 자동 지정된다 |
| 전원 | 터미널 | 3-5~3-7을 따라 .env, DB, 빌드, 셀프체크, bootRun을 한다 | `ALL PASS`, `Started WhatIfApplication`, `\dt`에 B1·B2 테이블 |
| B1 | IntelliJ | 첫 빌드에서 깨진 곳을 고쳐 PR로 올린다(3-7의 세 곳부터) | 두 사람 모두 `BUILD SUCCESSFUL` |
| 전원 | 계약 패키지 | CONTRACT.md 1·3·6·6A장과 openapi를 읽고 자기 담당 API·필드 목록을 적는다 | 담당 API 목록 1장 |
| B2 | IntelliJ → backend2/app/.../db/migration/b2 | plan·simulation·simulation_result 테이블을 b2/에 타임스탬프 버전 SQL로 쓴다 | bootRun 시 적용되고 `\dt`에 보인다 |

**주간 체크 (통과 못 하면 다음 주로 넘어가지 않는다)**

- [ ] 두 사람 모두 `BUILD SUCCESSFUL`, `ALL PASS`, `Started WhatIfApplication`을 봤다
- [ ] 두 사람 DB에 B1·B2 테이블이 다 보인다
- [ ] 두 사람 모두 브랜치를 한 번씩 push하고 PR을 합쳐 봤다
- [ ] .env가 GitHub에 없다

### 2주차 — 공통 오류 형식, 시설 API, 사전 검증

**이번 주 목표: P01~P03과 P05가 계약 examples와 같은 JSON을 돌려준다.**

이번 주 작업 장소: IntelliJ · 터미널(bootRun) · curl/Postman · 계약 패키지 examples

공통 오류 형식을 맨 먼저 만든다. B2도 같은 형식을 쓰기 때문이다. API가 맞는지는 curl 응답을 examples JSON과 비교해서 판단한다.

| 담당 | 어디서 | 구체적으로 할 일 | 이렇게 되면 끝난 것이다 |
| --- | --- | --- | --- |
| B1 | common | 오류 응답 형식(openapi Error 스키마), ApiErrorCode→HTTP 매핑, request_id 필터(X-Request-Id), CORS를 만든다 | 일부러 낸 400 응답이 Error 스키마와 같고 헤더에 X-Request-Id가 있다 |
| B1 | facility | P01 options, P02 facilities, P03 facility detail 컨트롤러를 만든다 | curl 응답이 examples 01~03과 같다. 없는 시설은 404 |
| B1 | scenario | 명시적 null(`fee: null`)과 모르는 키를 400으로 막는다 | 필드 생략은 통과, 명시적 null·모르는 키는 400 |
| B1 | facility·scenario 테스트 | 셀프체크 항목을 JUnit으로 옮긴다 | `./gradlew test` 통과 |
| B2 | simulation | (B2 담당 · B1은 실행하지 않음) Plan·Simulation 엔티티와 저장소를 만든다 | 저장 후 psql SELECT로 행이 보인다 |
| B2 | simulation | (B2 담당 · B1은 실행하지 않음) P05 validate: Gateway로 시설 확인 → ScenarioValidator 호출 → 결과를 HTTP로 바꾼다 | 정상은 examples 07, 업무 오류는 24와 같다. 형식 오류는 400 |

**주간 체크**

- [ ] P01~P03 응답이 examples 01~03과 같다
- [ ] P05가 정상·업무 오류·형식 오류·미지원 시설 4가지를 구분한다
- [ ] B2의 오류 응답도 common의 같은 형식을 쓴다

### 3주차 — 결과 검증기 완성, 접수와 worker

**이번 주 목표: B1 결과 검증기가 계약 규칙을 다 지키고, B2는 stub으로 P06에서 P08 COMPLETED까지 간다.**

이번 주 작업 장소: IntelliJ(JUnit) · curl/Postman · 계약 패키지 tests/check_contract.py

결과 검증기의 기준 명세는 check_contract.py의 check_prediction이다. Python 규칙을 하나씩 Java로 옮기고, 같은 fixture로 같은 판정이 나오는지 본다.

| 담당 | 어디서 | 구체적으로 할 일 | 이렇게 되면 끝난 것이다 |
| --- | --- | --- | --- |
| B1 | ai-client | AiResultValidator에 나머지 규칙을 옮긴다: 주차·운영일(휴무일 제외)·합계·변화율·구간·REAL 규칙 | check_contract.py 규칙과 1:1 대응표가 빈칸 없이 채워진다 |
| B1 | ai-client 테스트 | fixture 11·17·25·26 통과 테스트와 부정 사례 21개 거절 테스트를 JUnit으로 쓴다 | `./gradlew :ai-client:test` 통과 |
| B1 | scenario + CONTRACT.md | 검증기 남은 규칙을 마무리하고, 새 업무 코드 5개(INVALID_DATE_RANGE 등)를 CONTRACT 1장에 넣는 PR을 올린다 | 계약과 검증기의 코드 목록이 같다 |
| B2 | simulation | (B2 담당 · B1은 실행하지 않음) P06 접수와 Idempotency(CanonicalHasher 사용) | 같은 키·같은 body는 같은 simulation, 같은 키·다른 body는 409(examples 22). 정상은 examples 08 |
| B2 | simulation | (B2 담당 · B1은 실행하지 않음) DB worker(tick·lease): FixtureInternalAiClient로 Job을 넣고 결과를 받는다. AiResultValidator 통과 후 저장 → COMPLETED | P07이 RUNNING → COMPLETED(examples 09·10), P08이 examples 11과 같다 |

**주간 체크**

- [ ] 결과 검증기 JUnit이 통과 사례 4개, 거절 사례 21개를 모두 맞힌다
- [ ] stub만으로 P06 → P07 → P08 COMPLETED까지 간다
- [ ] 검증 실패한 결과는 저장되지 않고 FAILED + AI_RESPONSE_INVALID가 된다

### 4주차 — 실제 AI 서버 연결과 실패 처리

**이번 주 목표: Spring이 실제 FastAPI(MOCK 모드)와 통신하고, AI가 느리거나 죽어도 상태가 꼬이지 않는다.**

이번 주 작업 장소: IntelliJ · 터미널(Spring + FastAPI 동시 실행) · curl/Postman · AI팀과 회의

| 담당 | 어디서 | 구체적으로 할 일 | 이렇게 되면 끝난 것이다 |
| --- | --- | --- | --- |
| B1 + AI팀 | 회의 | AI base URL, X-Internal-Api-Key 전달 방식, I03의 simulation_id 멱등 동작을 맞춘다 | 합의 내용이 팀 노션에 있다(키 값은 적지 않는다) |
| B1 | ai-client | HttpInternalAiClient를 만든다. URL·키는 환경변수, connect 2s / read 5s(I01만 30s), 응답 스키마가 틀리면 AI_RESPONSE_INVALID | 실제 FastAPI의 H01·I02·I03·I04·I05가 examples 13·15·16·17·18과 같은 모양으로 온다 |
| B1 | facility | JDBC Gateway(Spring `JdbcClient`, B2와 같은 방식)를 만들고 `whatif.facility.gateway=memory\|jdbc`(기본 memory)를 jdbc로 전환한다 | 전환 전후 P01~P03 응답이 같다 |
| B2 | simulation | (B2 담당 · B1은 실행하지 않음) AI 실패 처리: 타임아웃(examples 21), 재시도 backoff 2·4·8s, deadline 180s 초과 → FAILED(examples 23) | AI를 꺼 두고 접수하면 재시도 후 FAILED가 된다 |
| B2 | simulation | (B2 담당 · B1은 실행하지 않음) Job 복구: 실행 중에 Spring을 재기동해도 lease가 끝난 Job을 다시 잡는다 | 재기동 후 같은 simulation이 COMPLETED가 된다 |
| B2 | simulation | (B2 담당 · B1은 실행하지 않음) (선택) P04: DRAFT Plan 저장과 I01 구조화 후보 | examples 04·05와 같다. 필수 E2E에는 넣지 않는다 |

**주간 체크**

- [ ] Spring에서 실제 FastAPI H01 호출이 성공한다
- [ ] AI를 끈 상태에서 접수하면 FAILED로 끝난다(RUNNING에 멈추지 않는다)
- [ ] 내부 API 키가 코드·yml·로그에 찍히지 않는다

### 5주차 — stub 교체와 MOCK E2E

**이번 주 목표: stub 없이 처음부터 끝까지 MOCK 시나리오가 끊김 없이 돈다.**

이번 주 작업 장소: IntelliJ(B1Beans) · curl/Postman · 계약 패키지 ACCEPTANCE.md · 팀 노션/이슈

| 담당 | 어디서 | 구체적으로 할 일 | 이렇게 되면 끝난 것이다 |
| --- | --- | --- | --- |
| B1 | backend1/wiring/B1Beans.java | stub 5개를 실제 구현으로 바꾼다 | B2 코드 변경 없이 빌드·테스트 통과 |
| 전원 | curl/Postman | MOCK E2E: P01~P03 → P05 → P06 → P07 → P08 | 마지막 P08이 examples 11과 같고, 그 simulation_id를 기록했다 |
| 전원 | ACCEPTANCE.md | E01~E28을 실제로 돌리고 NOT_RUN을 결과(PASS/FAIL)로 바꾼다 | 돌리지 않은 항목은 NOT_RUN 그대로 두고 이유를 적는다 |
| 전원 + Frontend | 브라우저 | 프론트 화면에서 같은 시나리오를 실행한다 | CORS 오류 없이 결과 화면이 뜬다 |
| 전원 | 팀 노션/이슈 | 테스트 기록: 날짜·환경, 성공/실패 T-ID, 오류 코드와 요청 JSON, 담당, 조치 기한, 스키마 버전, 마지막 성공 simulation_id | 기록 항목이 빠짐없이 채워져 있다 |

**주간 체크**

- [ ] B1Beans에 stub이 하나도 남아 있지 않다
- [ ] MOCK E2E가 두 사람 PC에서 각각 통과한다
- [ ] ACCEPTANCE 결과가 실제 실행 기록과 맞다(실행 안 한 항목을 PASS로 적지 않는다)

### 6주차 — AWS Lightsail 배포와 REAL 전환 준비

**이번 주 목표: 배포 서버에서 MOCK E2E가 돌고, REAL로 넘어갈 때 필요한 것이 목록으로 정리된다.**

이번 주 작업 장소: AWS Lightsail 콘솔 · SSH 터미널 · IntelliJ(deploy/) · Cloudflare Pages(Frontend)

| 담당 | 어디서 | 구체적으로 할 일 | 이렇게 되면 끝난 것이다 |
| --- | --- | --- | --- |
| B2 | deploy/ | (B2 담당 · B1은 실행하지 않음) Spring Dockerfile과 배포용 Compose(Spring·FastAPI·PostgreSQL, 내부망)를 만든다 | 로컬에서 `docker compose up`으로 세 서비스가 뜨고 E2E가 돈다 |
| B2 | Lightsail 콘솔 | (B2 담당 · B1은 실행하지 않음) 서울 리전 인스턴스를 만든다. 방화벽은 Spring HTTPS만 열고 5432·AI 포트는 닫는다 | 외부에서 5432·AI 포트 접속이 안 된다 |
| B2 | SSH 터미널 | (B2 담당 · B1은 실행하지 않음) 서버에 .env를 두고 Compose로 배포한다. 데모 접근키나 리버스프록시 접근 제한을 건다 | 배포 주소로 H01과 P01이 응답한다 |
| B1 | common(CORS) | 허용 origin에 Cloudflare Pages 주소를 추가한다(환경변수) | 배포된 프론트에서 CORS 오류가 없다 |
| 전원 | 배포 서버 | 배포 환경에서 MOCK E2E를 다시 돌린다 | 로컬과 같은 P08 결과 |
| B1 + AI/Data팀 | 회의 → 노션 | REAL 전환에 필요한 미확정 항목을 정리한다: NEW_PROGRAM 특징 목록, Before 검증 기준값, point_estimate_type, fallback 모델 목록 | 항목별 담당이 정해져 있다. 확정 전 REAL은 Before를 null로 둔다 |

**주간 체크**

- [ ] 배포 주소에서 MOCK E2E가 통과한다
- [ ] 공개 포트는 Spring HTTPS 하나뿐이다
- [ ] REAL 미확정 항목 목록과 담당이 노션에 있다

## 6. 막힐 때 먼저 볼 것

여기서 못 찾으면 2시간 안에 팀 채팅방에 오류 메시지 전체와 실행한 명령을 올린다.

| 증상 | 먼저 볼 것 |
| --- | --- |
| `gradlew`가 실행되지 않는다 | macOS·Git Bash는 `./gradlew`, PowerShell은 `.\gradlew`. `java -version`이 21인지. macOS에서 권한 오류면 `chmod +x gradlew` |
| 빌드 중 의존성을 못 찾는다 | 인터넷 연결, Spring Boot 버전 표기(build.gradle), 오타난 의존성 좌표 |
| `tools.jackson`을 못 찾는다 | Boot 4는 Jackson 3를 쓴다. app 모듈의 starter-web 의존성과 import 경로 |
| 앱이 DB 연결 오류로 죽는다 | `docker ps`에 postgres가 있는지, DB_PASSWORD 환경변수가 .env와 같은지 |
| Flyway가 적용되지 않는다 | backend2/app/build.gradle에 spring-boot-starter-flyway가 있는지, flyway.locations에 b1·b2가 둘 다 있는지, 파일 이름이 `V{yyyyMMddHHmm}__b1_이름.sql`(밑줄 두 개)인지 |
| "checksum mismatch" 오류 | 이미 적용된 SQL을 고쳤다. 되돌리고 새 버전 파일로 추가한다. 로컬에서만이면 볼륨을 지우고 다시 띄운다 |
| 키가 맞는데 400 오류 | snake_case인지, 계약에 없는 키를 보냈는지(fail-on-unknown-properties) |
| B2가 B1 Bean을 주입받지 못한다 | app이 `project(':wiring')`을 의존하고 com.whatif를 스캔하는지, B1Beans.java에 그 인터페이스 Bean이 있는지, 구현 클래스가 아니라 인터페이스 타입으로 받는지 |
| 응답이 examples와 조금 다르다 | openapi가 기준이다. 코드를 맞추거나, 계약이 틀렸으면 openapi부터 고치는 PR을 올린다 |
| merge 충돌 | 상대 모듈 파일을 건드렸는지. 작업 전 git pull을 했는지 |
