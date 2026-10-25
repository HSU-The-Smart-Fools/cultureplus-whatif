# Backend2 로컬 통합 실행 (Docker Compose)

PostgreSQL 16과 Spring Boot 앱(B1+B2 bootJar)을 Docker Compose로 띄운다. **로컬 MOCK 통합 실행용**이며 AWS 배포 구성이 아니다.

| 파일 | 내용 |
|---|---|
| `Dockerfile` | 멀티 스테이지. build: `eclipse-temurin:21-jdk` + Gradle wrapper로 `:app:bootJar`(테스트 제외). runtime: `eclipse-temurin:21-jre`, 비 root 사용자, 이미지 digest 고정. build context = `backend/` |
| `Dockerfile.dockerignore` | Dockerfile 전용 제외 목록(빌드 산출물, `.gradle`, `.env`, `docs`, 셀프체크 도구 등) |
| `compose.yml` | `db`(postgres:16-alpine, 외부 포트 없음, healthcheck) + `app`(DB healthy 후 시작, 127.0.0.1에만 포트) |
| `.env.example` | 환경변수 예시. 비밀번호는 비어 있다. `.env`는 Git 제외 |
| `compose-e2e.ps1` | 일회용 compose 프로젝트로 기동 → P01~P08 HTTP E2E → 재기동·데이터 보존 → Healthcheck·종료 신호·worker 복구 검사 → 자기 볼륨만 정리 |
| `compose.multi-test.yml` | **테스트 전용** override: App B(`app-b`, 호스트 포트 없음, 재시작 정책 없음) 추가, 두 앱 worker DEBUG 로그 |
| `compose-multi-e2e.ps1` | 같은 DB를 쓰는 앱 2개(worker 둘 다 ON)로 P06 동시 멱등·worker 경쟁·SIGKILL·재시작·DB 장애·deadline 검사 |
| `db-drafts/` | B2 DB 마이그레이션 초안과 DB 테스트(143건) |

팀 통합 준비 문서:

| 문서 | 대상 | 내용 |
|---|---|---|
| `BACKEND2_HANDOFF.md` | 전체 | Backend2 인수인계: 범위·구조·실행·테스트·환경변수·B1/AI 연동 지점·제한사항·시연 전 확인·서버 이전 참고 |
| `FRONTEND_INTEGRATION.md` | Frontend | P01~P08 호출 순서, Idempotency-Key, polling, 오류·request_id, MOCK 문구, CORS, 새로고침 복원 |
| `AI_ACCEPTANCE_TESTS.md` | B1·AI·B2 | 실제 AI 연동 수용 테스트(I01~I05·H01, I03 멱등), `i03-resend-allowed` 변경 조건 |
| `CONTRACT_OPEN_ITEMS.md` | 계약 담당·B1·AI | B2 관련 CONTRACT 1.3.1 미확정 사항(소스 위치·현재 동작·관련 테스트·결정 주체) |
| `INTEGRATION_BLOCKERS.md` | 전체 | 통합 차단 사항, 담당자별 완료 조건, 실제 AI 통합 최소 조건, B2 해결 사항(Phase 5D) |
| `PHASE5D_HARDENING.md` | B1·AI·B2 | Phase 5D 수정(UNSUPPORTED 종료, DB 시계 기준 deadline, `updated_at` 역행 방지)의 상세·시계 분석·테스트 기록 |

## 실행

```powershell
cd deploy\backend2
copy .env.example .env      # DB_PASSWORD를 직접 채운다
docker compose up -d --build --wait
curl http://127.0.0.1:8080/api/v1/planner/options
docker compose logs -f app
docker compose down          # 볼륨(whatif-b2-db)은 남는다
```

`compose.yml`이 이 폴더 기준 상대 경로(`../../backend`)로 빌드하므로 저장소 구조를 유지해야 한다.

## 환경변수 (`.env`)

| 변수 | 기본값 | 설명 |
|---|---|---|
| `DB_PASSWORD` | (필수) | PostgreSQL 비밀번호. 없으면 compose가 시작하지 않는다 |
| `POSTGRES_DB`, `DB_USER` | `whatif` | DB 이름·사용자 |
| `APP_PORT` | `8080` | 앱 포트(127.0.0.1에만 열림) |
| `WHATIF_DEMO_FORECAST_ORIGIN` | (비움) | MOCK 통합시험의 고정 기준일(CONTRACT 4장 forecast_origin 항목). B1 Fixture 결과가 `2026-10-14` 기준이라 worker E2E에는 이 값이 필요하다. 비우면 서울 오늘 날짜 → Fixture 결과 검증이 실패해 FAILED가 정상이다 |
| `WHATIF_WORKER_ENABLED` | `false` | DB worker. MOCK 통합시험에서만 `true` |
| `WHATIF_WORKER_TICK`, `WHATIF_WORKER_MAX_CONCURRENT_JOBS` | `2s`, `4` | worker 주기·동시 처리 수 |
| `WHATIF_CORS_ALLOWED_ORIGINS` | (비움) | CORS 허용 출처(B1 설정) |
| `JAVA_OPTS` | (비움) | JVM 옵션 |

- `WHATIF_DATA_MODE`는 compose에서 **MOCK 고정**이다. AI는 B1 wiring의 `FixtureInternalAiClient`(앱 안의 고정 응답)이고 실제 AI 서비스가 없으므로 REAL로 표시하지 않는다.
- `ai/api/mock_server.py`는 예전 계약(`/internal/predict`)이라 v1.3 I01~I05와 맞지 않고, B1에 HTTP AI 클라이언트도 아직 없어 compose에 넣지 않았다.
- DB 접속 정보는 `DB_URL`(compose가 `jdbc:postgresql://db:5432/...`로 만든다)·`DB_USER`·`DB_PASSWORD`로 앱에 들어간다. 이미지에는 설정·비밀번호가 없다.

## Healthcheck (Spring Boot Actuator)

Spring 앱 자체의 상태다. FastAPI 내부 Health API(H01)와는 별개다.

| 경로 (관리 포트 8081) | 내용 | 용도 |
|---|---|---|
| `/actuator/health/liveness` | 프로세스 상태만. DB 장애와 무관하게 UP | 오케스트레이터의 재시작 판단(ECS·K8s에서 연결) |
| `/actuator/health/readiness` | 앱 준비 상태 + DB 연결. DB 장애 시 503 DOWN | Docker `HEALTHCHECK`, 트래픽 수신 판단 |

- 관리 포트(8081)는 compose가 호스트에 공개하지 않는다. 공개 API 포트(8080)에는 actuator가 없고(404), `health` 외 엔드포인트는 열지 않는다.
- 응답은 `{"status":"UP"}`/`{"status":"DOWN"}`뿐이다(구성요소, DB URL, 상세 없음).
- DB가 멈추면 컨테이너가 `unhealthy`가 되지만 Docker는 그것만으로 재시작하지 않는다. DB가 돌아오면 `healthy`로 복귀한다.
- 종료 신호: `java`가 PID 1(`exec`)이라 SIGTERM을 직접 받는다. `server.shutdown: graceful`(최대 20초)로 처리 중 요청을 마치고, worker 스레드 풀과 DB 풀을 닫는다. `stop_grace_period: 60s`.

## 기동 순서와 Flyway

`app`은 `db`의 `pg_isready` healthcheck가 통과한 뒤 시작한다. 앱이 기동하면서 Flyway가 `classpath:db/migration/b1`(B1 2개) + `b2`(B2 3개)를 적용하고, 재기동 시에는 "No migration necessary"로 다시 적용하지 않는다.

## E2E 검사

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File deploy\backend2\compose-e2e.ps1 [-AppPort 18080] [-KeepVolume]
```

실행마다 고유한 프로젝트 이름(`whatif-b2-e2e-<random>`)을 써서 위의 기본 프로젝트(`backend2`)와 그 볼륨을 건드리지 않는다. 비밀번호는 무작위로 만들어 저장소 밖 임시 파일에만 쓴다. 끝나면 `compose down` 후 **이 실행이 만든 볼륨 하나만** 이름으로 지운다(`down -v`는 쓰지 않는다). 확인 항목:
- 기본: 컨테이너 Java 21·비 root·포트 노출 범위, Flyway 5건, P01~P03 = examples/01~03, P04→P05→P06→worker→P07→P08(= examples/11), 같은 key 재전송, DB 저장값, 앱 재시작·DB 재시작·전체 down/up 뒤 결과·멱등·데이터 보존, 앱 ERROR 로그 없음.
- H(Healthcheck): readiness·liveness, 관리 포트 비공개, DB 정지 → readiness 503·unhealthy·liveness UP·재시작 없음, DB 복구 → healthy.
- G(종료): SIGTERM에 JVM이 스스로 종료(SIGKILL 아님), graceful shutdown·DB 풀 종료 로그, 재시작 후 healthy.
- R(worker 복구): worker를 끈 채 5건을 접수하고, 일부는 "앱이 죽었을 때"의 중간 상태를 SQL로 만든 뒤(**테스트 전용**) worker를 켠다.
  - A: QUEUED·ai_job_id 없음 → COMPLETED
  - B: ai_job_id 있음, 죽은 worker의 lease가 남음 → 만료 전에는 손대지 않고, 만료 후 같은 ai_job_id로 I04부터 → COMPLETED
  - C: AI 완료 후 결과 저장 전(SAVE_RESULT 99) → 같은 ai_job_id로 I05 재조회, 결과 1건 → COMPLETED
  - D: deadline 지남 → AI 호출 없이 FAILED AI_TIMEOUT(DISPATCH), 결과 없음
  - E: I03 응답 유실(ai_job_id 없음, 이미 claim된 적 있음) → 재전송 금지 정책대로 deadline까지 보류 후 FAILED AI_TIMEOUT. **복구되지 않는 것이 현재 정책이다**(`i03-resend-allowed: false`).

스크립트는 한글 주석이 있어 **UTF-8 BOM**으로 저장한다. BOM이 없으면 Windows PowerShell 5.1이 CP949로 읽어 일부 줄이 주석에 흡수될 수 있다.

## 다중 인스턴스 검사 (App A + App B, 같은 DB)

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File deploy\backend2\compose-multi-e2e.ps1 [-AppPort 18082] [-KeepVolume]
```

`compose.yml` 위에 `compose.multi-test.yml`을 겹쳐 일회용 프로젝트(`whatif-b2-multi-<random>`)로 띄운다. 기본 단일 앱 compose는 바뀌지 않는다. App B는 호스트 포트가 없어 요청은 컨테이너 안에서 보낸다. 어느 앱이 어떤 작업을 처리했는지는 두 앱의 worker DEBUG 로그("worker tick processed")로 본다.

- P: 같은 key·body를 A와 B에 같은 순간(컨테이너 시계 barrier) 전송 → 같은 202, Simulation·Plan 1개. 같은 key·다른 body 동시 전송 → 202 하나, 409 IDEMPOTENCY_CONFLICT 하나
- M: 20건을 두 앱에 나눠 접수 → 두 worker가 나눠 처리, 작업마다 결과 1건, 완료 전환·I03(DISPATCHED) 1번
- K: **실제 SIGKILL**. 테스트 세션이 `simulation_result`에 EXCLUSIVE 잠금을 걸어 두 앱 worker를 결과 저장 트랜잭션 안에 멈춘다(앱 코드 훅 없음). App B를 `docker kill` → B 트랜잭션 롤백(결과 없음), B의 lease가 남은 동안 A가 손대지 않음, 만료 후 A가 재선점해 완료, B의 version으로 하는 늦은 갱신은 0건
- D: App B 재시작 → 두 앱이 다시 처리, 이전 결과 불변
- H: 두 앱 readiness, DB 정지 → 둘 다 503·unhealthy(재시작 없음), 복구 → healthy
- S: **SQL로 만든 상태(테스트 전용)**: deadline 초과·I03 응답 유실 → 두 worker 모두 I03를 보내지 않고 FAILED AI_TIMEOUT, 결과 없음, 최초 request_id 보존
- L: DB 비밀번호가 로그에 없음

AI는 B1 Fixture라 "외부 AI 서버에서 I03가 정확히 한 번 실행됨"은 이 검사로 보장하지 않는다(B2가 I03를 한 번만 보냈다는 것은 앱 로그로 확인).

## 알려진 제약 (B1·AI·계약)

- B1 Fixture가 MOCK 고정 조건 밖도 예측 가능으로 답하고, `AiResultValidator`가 주차·합계·구간을 검증하지 않는다. 정상 E2E는 MOCK 고정 조건(examples/06)만 쓴다.
- I01 Fixture는 후보를 항상 빈 배열로 준다.
- 실제 `HttpInternalAiClient`가 없어 실제 AI 연동·I03 재전송 멱등은 시험할 수 없다.
- P07 steps[]의 QUEUED·단계 없는 RUNNING 규칙은 B2 구현 기준이다(CONTRACT 1.3.1 O-01·O-03). I04 UNSUPPORTED는 1.3.1 O-02·O-05대로 처리한다. 허용 원인 4개만 UNSUPPORTED이고, 원인이 없거나 목록 밖이면 FAILED + `AI_RESPONSE_INVALID`이며, 이전 버전의 원인 없는 행은 조회 시 변환한다(`CONTRACT_OPEN_ITEMS.md` O-02·O-05).
