# Phase 4A — PostgreSQL / Public 1.4 통합 검증

검증일: 2026-11-16. 작업 브랜치: `codex/ai-contract-phase1`.

## 시험의 의미

실제 PostgreSQL과 Spring Boot HTTP, JDBC Repository, Backend2 Worker, Backend1 REAL Catalog/Manifest/HTTP Client를 사용한다. AI만 JDK HttpServer 합성 응답이다. 합성 Manifest의 파일·해시·approved 값은 시험 자료에만 해당하며 실제 모델 승인이나 Python 구현 증거가 아니다. 실제 AI 서버·Python 모델·Frontend는 실행하거나 수정하지 않는다.

시험용 실제 DB에서 P06 → QUEUED → I03 → I04 QUEUED/RUNNING/COMPLETED → I05 → 결과 검증 → Public 1.4 구성 → 결과 INSERT와 완료 전환 → P07/P08을 검증한다. 스케줄링을 결정적으로 제어하려고 앱의 자동 Worker 스케줄러는 끄고 실제 `SimulationWorker.runOnce()`를 호출한다. 단순 DTO/메모리 Repository 시험이 아니지만 운영 tick 간격·장시간 부하 시험도 아니다.

## DB 격리와 안전 범위

- 기존 `backend-db-1`, `127.0.0.1:5432`, 기존 named volume은 변경하지 않는다.
- 이번 실행: `cp-phase4a-e7c0925ac608`, 이미지 `postgres:16`, PostgreSQL 16.16, `127.0.0.1:54492`, DB/사용자 `whatif_it`.
- 데이터 디렉터리는 `/var/lib/postgresql/data` tmpfs다. 기존 개발 volume을 연결하지 않는다. 새 시험 DB에 Flyway 5개를 적용한다.
- 앱 HTTP/관리 포트와 합성 AI HTTP 포트는 모두 임의 포트다. 합성 AI와 신규 앱 공개 포트는 loopback에 바인딩한다.
- 이번 실행 도구는 이름뿐 아니라 컨테이너 ID와 `cultureplus.phase4a=true` label, 개발 DB와 다른 포트를 확인한다. 비밀번호는 임의 생성하여 실행 프로세스에만 전달한다. 작업 중 재사용용 자격 파일은 Windows 사용자에 묶인 암호화 CLIXML이며 시험 종료 후 제거한다. 보고서/명령 출력에는 비밀번호를 기록하지 않는다.
- 시험은 테이블 TRUNCATE, deadline/lease/version 변경, 오류 유발 trigger 생성/제거를 **시험 DB에만** 수행한다. 제품 마이그레이션은 수정하지 않는다.
- 시험 종료 시 이 컨테이너만 제거한다. 기존 개발 DB는 행 수와 전체 행 JSON의 집계 MD5를 전후 비교하여 보존을 확인한다. 이는 데이터 내용 비교이며 DB 내부 통계/접속 이력의 불변을 뜻하지 않는다.

## 실제 변경

1. `backend1/ai-client/.../http/AiErrorMapper.java`: BAI-1.1 I04/I05의 HTTP 500 계산 오류가 일시 장애로 재시도되던 문제를 수정했다. BAI-1.1의 500은 영구 오류, 유효한 `429 AI_BUSY`는 일시 오류로 분류한다. 기존 legacy 1.3 분기와 Worker의 I03 재전송 gate는 유지한다.
2. `backend1/ai-client/.../http/Bai11HttpContractTest.java`: I04/I05 각각 429/500/503 분류를 실제 합성 HTTP 응답으로 검증하는 6개 시험을 추가했다.
3. `backend2/app/src/test/java/com/whatif/app/web/Public14PostgresIT.java`: 실제 PostgreSQL/Boot/HTTP/Worker 통합 시험 15개와 시험 전용 합성 AI 서버를 추가했다.
4. `backend2/app/build.gradle`: 기존 Manifest/공식 합성 응답 builder를 **test classpath에만** 재사용한다. 제품 JAR에는 포함하지 않는다.
5. `backend2/simulation/run-jdbc-it.ps1`: 생성한 격리 DB에만 시험용 명시적 허용 변수를 전달하고 관리 포트를 임의 배정한다. 추가한 프로세스 환경값은 복원한다.
6. 이 문서.

Backend2 제품 Worker/DB 스키마/P01~P08 URL/운영 기본 설정에는 변경이 없다. 기존 승인된 B1 경로 수정과 Phase 1~3 변경은 보존한다.

## 신규 통합 시험 15개

| 시험 | 실제 확인 |
|---|---|
| 정상 흐름 | P06 202, DB QUEUED, I03 ID 저장, I04 QUEUED/RUNNING/COMPLETED, I05, DB COMPLETED, P07 200, P08 200 |
| DB JSONB 일치 | 저장된 Public JSON과 HTTP P08 응답의 JSON 구조/값 일치 |
| 멱등성 | 동일 키/동일 본문은 동일 접수 응답과 1개 DB 작업, 다른 본문은 409, I03 1회 |
| 일시 장애 | I04 503 이후 attempts 증가, 같은 ai_job_id 유지, 복구 후 완료, I03 재접수 없음 |
| 영구 오류 | I04 500 MODEL_OUTPUT_INVALID 후 FAILED, 추가 폴링/결과 저장 없음 |
| Job 유실 | I04 404 AI_JOB_NOT_FOUND 후 FAILED, 새 I03 없음 |
| 결과 오류 | 주차/기간 합계가 다른 응답을 AI_RESPONSE_INVALID로 거부, 결과 행 없음 |
| 미검증 구간 | Manifest가 허용하지 않은 lower/upper 응답 거부, 임의 구간 생성 없음 |
| 통신 timeout/deadline | I04 read timeout 후 폴링 재시도 가능, DB deadline 만료 후 FAILED AI_TIMEOUT |
| I03 응답 유실 | 합성 서버에는 Job이 있지만 접수 응답이 timeout인 경우 I03 1회만 수행, FAILED AI_TIMEOUT. 자동 복구 성공으로 표시하지 않음 |
| 실제 앱 재시작 | Spring context/HTTP 서버/DB pool 종료 후 재기동, 같은 DB ai_job_id로 I04/I05부터 복구; 합성 AI 메모리 ledger만 유지 |
| 생성 flag 변경 | Public 1.4 생성 설정을 끈 앱으로 재시작해도 저장된 1.4 조회 유지 |
| 트랜잭션 장애 | PostgreSQL trigger로 COMPLETED UPDATE를 실패시켜 앞선 결과 INSERT까지 롤백 확인, trigger 제거 후 같은 Job으로 완료 |
| 오래된 소유자 | I05 중 다른 DB 갱신으로 lease/version을 바꿔 늦은 Worker의 저장을 막고 결과 행 0개 확인; 새 Worker가 동일 Job을 복구하여 1개 결과 저장 |
| 미지원 시설/버전/Fixture | 미지원 시설 P06 422 및 작업 0개; 알 수 없는 저장 버전 P08 500/원본 불변; Fixture는 생성 flag=true여도 MOCK/1.3 유지, REAL 런타임에서도 저장 복원; 저장 MOCK을 REAL로 위장하면 500 |

위 표는 일부 행에 관련 검증을 묶었다. 정확한 JUnit 메서드별 수는 15개다. 기존 JDBC 동시성 시험은 별도 물리 연결과 잠금 경쟁을 사용하여 SKIP LOCKED, 동일 version 경쟁, 만료 lease 재획득, 중복 Worker, 오래된 소유자의 INSERT 롤백도 검증한다.

## Public 1.4 의미와 남은 구간 제한

합성 일정은 2026-11-23~2026-12-06, 토/일 14:00~20:00, 휴무 없음이다. 요청 시작일 기준 7일 창 두 개(11/23~29, 11/30~12/06)에 실제 운영일 네 날짜를 집계한다. 시험 전용 ForecastOriginPolicy의 Clock은 2026-11-16으로 고정한다. PostgreSQL lease/deadline 및 Worker 시계는 실제 시계를 사용한다. REAL에 MOCK 전용 demo-origin 설정을 넣지 않는다.

Before 100+200=300, After 110+220=330, 차이 30/10%는 **합성 시험값**이다. 동일 미래 운영일에 신규 프로그램을 제외/포함한 조건부 비교이며 인과효과가 아니다. target=`OFFICIAL_ATTENDANCE`, unit=`PERSONS`, aggregation=`REQUEST_RELATIVE_7_DAY_OPERATING_DAYS`; Culture+ 시설 유입이나 순방문자와 동일시하지 않는다. 운영시간은 보존하되 `PARTIALLY_APPLIED / DAILY_GRAIN_ONLY`로 고지한다.

Manifest 검증은 일정별 80% 구간 evidence가 없어 `period_interval_validated=true`를 차단한다. 따라서 실제 REAL Wiring을 거친 정상 결과는 lower/upper=null, `INTERVAL_NOT_VALIDATED_FOR_SCHEDULE`이다. 숫자 80% 구간의 실제 모델 보정/coverage와 운영 활성화는 **미완료/차단 항목**이다. 이 시험을 통과시키려고 Manifest 보호를 우회하거나 수치를 추정하지 않는다.

## 실행 명령과 결과

JDK 21과 Gradle Wrapper, 기존 MS949/Mockito 시험 실행 옵션을 사용했다. 비밀번호·DB URL은 시험 러너의 프로세스 환경으로 전달했다. 일반 개발 `.env`와 DB는 재사용하지 않았다.

```powershell
# backend 디렉터리, 반드시 러너가 만든 일회용 DB에서만 실행
.\gradlew.bat :simulation:jdbcIntegrationTest :app:appIntegrationTest --console=plain
.\gradlew.bat build --rerun-tasks --console=plain
```

개발자가 새 일회용 DB를 만들고 시험하려면 Docker/JDK를 해당 프로세스에서 준비한 후 저장소 루트에서 다음 러너를 사용한다. 일반 개발 DB 접속값을 직접 넣고 태스크를 실행하지 않는다.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File backend\backend2\simulation\run-jdbc-it.ps1 -Image postgres:16
```

실행 환경에 Mockito dynamic attach 제한이 있으면 기존 프로젝트 검증에 사용한 시험용 javaagent 설정도 적용해야 한다. 이번 실행은 저장소 밖 `work/test-agent.init.gradle`을 재사용했다. 해당 파일은 제품 실행 의존성이 아니다.

| 범위 | 테스트 수 | 결과 |
|---|---:|---|
| 기본 전체 test | 536 = 기존 530 + 신규 오류 분류 6 | 실패/오류/스킵 0 |
| simulation JDBC | 128 | 실제 PostgreSQL, 실패/오류/스킵 0 |
| app HTTP | 69 = 기존 54 + 신규 15 | 실제 Boot/HTTP/PostgreSQL, 실패/오류/스킵 0 |
| 합계 | 733 | 서로 다른 시험 집합이며 재실행을 중복 합산하지 않음 |

전체 build의 `--rerun-tasks` 실행은 38개 actionable task가 모두 실제 실행됐다. JDBC/app 통합 태스크도 실제 실행됐다. 의존성 다운로드/Gradle 캐시까지 비활성화했다는 뜻은 아니다. 통합 실행에서는 변경 없는 compile/JAR 태스크의 UP-TO-DATE 재사용이 있다.

## Phase 4B 시작 조건과 절차

1. AI팀이 BAI-1.1 I01~I05/H01, 영속 Job 저장소, simulation_id+동일 payload 멱등성, 충돌, 응답 유실/AI 재시작 복구, deadline/만료 정책을 구현한다. 기존 프로토타입 메모리 `/jobs`만으로 충족했다고 보지 않는다.
2. 승인 가능한 모델/자료/feature/anchor/cap 및 source cutoff 증거를 로컬에서 확보한다. 실제 시설별 지원 날짜/요일/프로그램/휴관/지표와 model/snapshot composite hash를 확인한 Manifest를 생성한다. 합성 Manifest를 복사해 승인하지 않는다.
3. 80% 숫자 구간이 필요하면 일정별 보정 evidence와 Manifest 검증 확장을 먼저 구현·검증한다. 미확인 구간은 null/사유 코드를 유지한다.
4. 새 격리 DB에서 실제 AI URL/key/Manifest를 process-local 설정으로 전달한다. `WHATIF_DATA_MODE=REAL`, `WHATIF_AI_CLIENT=http`, BAI-1.1 계약 선택, 승인된 Manifest 경로, 검증된 timeout/lease를 사용한다. Public 1.4 생성은 해당 시험 환경에서만 명시적으로 켠다. REAL의 `WHATIF_DEMO_FORECAST_ORIGIN`은 비운다.
5. P06→P07→P08 정상/실패, 동일 모델·snapshot·origin·창·합계·부분 적용 고지, 앱/AI 양쪽 재시작을 실제로 시험한다. Python 영속 멱등성 증거가 확인되기 전에는 I03 resend=false를 유지한다.
6. Frontend팀이 별도 권한/작업에서 Public 1.4 지표·주차·null 구간·고지를 지원한 뒤 일반 사용자 REAL 기능을 함께 배포한다. 이번 단계는 Frontend 수정/브라우저 재검증을 포함하지 않는다.

이 결과는 백엔드 저장·상태·복구 계약에 대한 검증이며 실제 모델의 예측 정확도, 인과효과 또는 실제 Python Job 영속성 검증이 아니다.
