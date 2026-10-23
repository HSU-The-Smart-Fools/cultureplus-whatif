# Backend2 DB 마이그레이션 초안 (v1.3 + C1~C5 합의)

> **초안이다.** Flyway 실행 경로가 아니며 애플리케이션이 읽지 않는다.
> 실제 위치(`backend/backend2/app/src/main/resources/db/migration/b2/`)로 옮기는 것은 Phase 4C-4에서 한다.

기준: 통합설계서 v1.3(2026-10-12) 부록 D 2~8, 계약 패키지 v1.3 `CONTRACT.md` 2~8장, `openapi_v1.3.yaml`,
B1·B2가 합의한 C1~C5(2026-10-15, CONTRACT 1.3.1 반영 전). 1.3.1이 확정되면 이 문서와 SQL을 다시 대조한다.

## 파일

이름 규칙(B1·B2 합의, `backend/README.md` 4장): `V{yyyyMMddHHmm}__{b1|b2}_{설명}.sql`. B2 버전은 B1 마지막 버전(`202610141344`)보다 크다.

| 파일 | 목적 |
|---|---|
| `V202610150136__b2_create_plan.sql` | 기획안 원문·설명 속성 후보·확정 Scenario. DRAFT → SEALED |
| `V202610150137__b2_create_simulation.sql` | 접수 snapshot, Public 상태, DB worker 큐(dispatch_state·lease·재시도·deadline), 낙관적 잠금 |
| `V202610150138__b2_create_simulation_result.sql` | 검증된 결과 영구 저장. P08은 `public_result_jsonb`를 그대로 반환 |

이전 초안 `V2_01~V2_03`(브랜치 `origin/backend2/db-drafts`)은 위 파일로 대체되었다. 공유 DB에 적용된 적은 없다.

관계: `plan 1 ── 0..1 simulation 1 ── 0..1 simulation_result`

B1(`facility_master`, `facility_event_map`)·AI(`ai_job`, manifest) 테이블은 만들지 않고 FK도 걸지 않는다.
시설 정보는 Gateway로 받아 `simulation.facility_snapshot_jsonb`에 저장한다.

## 계약상 확정 사항 (명세 근거)

- 테이블·컬럼 이름: 부록 D 8 / CONTRACT 8의 목록 + C1~C3 컬럼.
- `simulation.plan_id` FK + UNIQUE → Plan 하나에 Simulation 하나 (SEALED Plan 재사용은 409 PLAN_ALREADY_USED).
- `simulation.idempotency_key` UNIQUE → 동시 POST 중 한 건만 접수. 키 형식 `^[A-Za-z0-9_-]{8,100}$`(openapi P06 헤더).
- `simulation.ai_job_id` nullable UNIQUE → I03 수락 즉시 저장, 재시작 시 I04부터 복구.
- `simulation_result.simulation_id` PK = FK → Simulation 하나에 Result 하나.
- 상태 6개(QUEUED/RUNNING/COMPLETED/FALLBACK/UNSUPPORTED/FAILED), 단계 3개(DISPATCH/PREDICT/SAVE_RESULT), data_mode MOCK/REAL.
- `forecast_origin`은 `date`(openapi `format: date`, 서울 날짜). 시각 컬럼은 `timestamptz`.
- 결과 저장 후에만 progress=100, terminal에서 current_step=null, 완료 계열 error=null, 실패 진행률은 마지막 0~99 보존.
- `version` 컬럼으로 낙관적 잠금. 늦은 worker는 `WHERE version=? AND status IN ('QUEUED','RUNNING')`로 0건 갱신.
- 결과 INSERT와 COMPLETED/FALLBACK·DONE 전환은 한 트랜잭션 (애플리케이션 책임, DB는 PK=FK로 중복만 차단).

## C1~C5 합의 반영

| ID | 반영 | 테스트 |
|---|---|---|
| C1 | `fallback_model_versions_jsonb jsonb NOT NULL DEFAULT '[]'`, 배열 CHECK. I02 재검증 결과를 저장해 AiResultValidator 기준으로 쓴다 | 생략 시 `[]`, 명시값 보존, NULL·비배열 거절 |
| C2 | `steps_jsonb` 제거, `failed_step varchar(12)` 추가. P07 steps[]는 status·progress·current_step·failed_step으로 계산한다. CHECK: 값 3개 / FAILED 필수 / QUEUED·RUNNING·COMPLETED·FALLBACK 금지. UNSUPPORTED는 제한 없음(미확정) | FAILED+NULL, 정의 외 값, 진행 중·완료 계열에 값 거절, FAILED+유효 값 허용, UNSUPPORTED는 NULL·값 모두 허용됨을 확인 |
| C3 | `request_id varchar(100) NOT NULL` = 최초 P06 요청 ID. worker·AI 호출·저장 error에 쓴다. P07 응답의 X-Request-Id(조회 요청 ID)와 다르다 | 저장, NULL 거절, 100자 허용, 101자 거절(22001) |
| C4 | `dispatch_state` ∈ PENDING / POLLING / DONE. CHECK: DONE ⇔ terminal 상태, PENDING ⇒ ai_job_id NULL, POLLING ⇒ ai_job_id NOT NULL. 소유권은 lease_until·version | 각 위반 거절, PENDING→POLLING(I03 수락), 종료 시 DONE, DONE 이후 POLLING 복귀 거절 |
| C5 | `attributes_jsonb NOT NULL DEFAULT '[]'`. DRAFT: 원문·사전 NOT NULL, scenario·sealed_at NULL. SEALED: scenario·sealed_at NOT NULL. 원문 NULL ⇔ 사전 NULL. 원문이 없으면 후보 `[]` | DRAFT+scenario/sealed_at, 원문·사전 쌍, 직접 SEALED 기본값 `[]`, 빈 배열 외 후보 거절, DRAFT→SEALED 시 원문·후보·사전 보존 |

## 구현상 결정 (명세에 직접 없음, 계약과 충돌 없음)

- 일관성 CHECK와 JSONB 타입(object/array) CHECK. 부분 인덱스 `ix_simulation_claim(next_attempt_at)`, `ix_simulation_deadline(deadline_at)` — `WHERE status IN ('QUEUED','RUNNING')`.
- 길이: ID는 openapi `maxLength 100` → `varchar(100)`. 길이 제한이 없는 `ai_job_id`·`data_snapshot_id`·`model_version`·해시는 `text`.
- `ON DELETE`는 기본(RESTRICT). MVP에 삭제/TTL 없음.
- **`next_attempt_at timestamptz NOT NULL DEFAULT now()`**: 생략하면 즉시 claim 대상. 재시도 시 백오프(2/4/8초, 최대 10초, deadline 상한) 후 시각으로 갱신. nullable이면 `NULL <= now()`가 참이 아니어서 작업이 영구 누락된다.
- worker claim 조건: `status IN ('QUEUED','RUNNING') AND next_attempt_at <= now() AND (lease_until IS NULL OR lease_until < now())` + `FOR UPDATE SKIP LOCKED`. DONE ⇔ terminal CHECK가 있으므로 status 조건과 dispatch_state 조건은 같은 집합이다.

## 미확정 (CONTRACT 1.3.1에서 결정, SQL은 제한하지 않음)

1. QUEUED일 때 `current_step` 세부 규칙 (NULL과 3개 단계 모두 허용 중).
2. UNSUPPORTED일 때 steps[]·`failed_step` (NULL과 값 모두 허용 중).
3. UNSUPPORTED의 error 필수 여부 (FAILED만 필수).
4. `public_request_hash` 형식 CHECK(소문자 hex 64자) 추가 여부.
5. `CONTRACT.md:40`의 "Flyway 버전은 B1 = V1_xx, B2 = V2_xx"와 8장 컬럼 목록 정정.
6. ID 발급 형식(`SIM_`/`PLN_` 접두어 등)과 `poll_after_ms` 저장 여부(현재 스키마 영향 없음).

## 자동 테스트 실행

필요: Windows PowerShell 5.1 이상, Docker Desktop(실행 중). 저장소 루트에서:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File deploy\backend2\db-drafts\tests\run-db-tests.ps1
```

- 종료 코드 `0` = 전체 통과, `1` = 하나라도 실패(예상 외 SQL 오류, 판정 개수 부족, 정리 실패 포함).
- 옵션: `-Image postgres:16-alpine`(기본, compose와 같은 메이저), `-ReadyTimeoutSec 90`, `-HoldSeconds 5`(동시성 시험의 잠금 유지 시간).
- 이미지가 없으면 처음 한 번 `docker pull`이 실행된다.

동작:
1. 고유 이름(`cp-b2-dbtest-<random>`)의 일회용 PostgreSQL 16 컨테이너 생성 — `--network none`, 포트 미공개, 볼륨 없음(tmpfs), 컨테이너 내부 trust 인증. 이 폴더와 B1 마이그레이션 폴더(`backend/backend1/wiring/src/main/resources/db/migration/b1`)를 읽기 전용으로 연결한다.
2. B2 단독: 테스트 DB 3개(`t_main`, `t_conc`, `t_race`)에 B2 3개를 버전 순으로 적용.
3. B1+B2 통합: `t_integ`에 B1 2개와 B2 3개를 Flyway 버전 순으로 적용. 파일 이름 규칙·버전 중복·"B2 버전 > B1 마지막 버전"과 B1/B2 사이 FK 0건을 확인한다.
4. `tests/sql/10_main_tests.sql`(B2 단독 DB): 스키마·C1~C5·접수·claim/lease/재시도·dispatch_state·상태 전이·failed_step·terminal 보호·낙관적 잠금·결과 원자성.
5. 세션 2개 동시성: `FOR UPDATE SKIP LOCKED` 동시 claim, 같은 Idempotency-Key 동시 접수.
6. `t_race`: 종료 상태 보호(단일 세션)와 게이트 동기화 경쟁 시험(아래 "경쟁 시험")을 실행하고 최종 DB 상태를 확인한다.
7. 성공 여부와 관계없이(오류·Ctrl+C 포함) `finally`에서 테스트 컨테이너 삭제.

이 러너는 psql로 SQL을 실행한다. Flyway 엔진 실행이 아니다.

판정 방식:
- 기대 위반 시험은 SQLSTATE와 **제약 이름(또는 NOT NULL 컬럼)**이 모두 일치해야 PASS. 제약·컬럼 이름이 없는 오류(22001 길이 초과)는 `-`로 비교한다. 다른 오류·다른 제약·예상 외 성공은 FAIL.
- 위반 시험은 의도한 CHECK 하나만 어기도록 나머지 컬럼을 정상값으로 둔다(PostgreSQL은 CHECK를 이름순으로 평가해 처음 위반한 것을 보고한다).
- 판정 줄 밖의 SQL 오류는 `ON_ERROR_STOP=1`로 스크립트를 중단시키고 FAIL 처리.
- 판정 줄 개수가 기대값(B2 적용 3 + 통합 7 + 단일 세션 89 + 동시성 4 + 종료 보호·경쟁 40 = 143)과 다르면 실패.

| 파일 | 내용 |
|---|---|
| `tests/run-db-tests.ps1` | 컨테이너 생성·정리, B2 단독·B1+B2 통합 적용, 실행, 판정 집계 |
| `tests/sql/00_helpers.sql` | 판정 함수(`t_expect_ok`, `t_expect_violation`, `t_check`)와 시험 데이터 생성기. 테스트 DB에만 설치 |
| `tests/sql/10_main_tests.sql` | 단일 세션 시험 89건 |
| `tests/sql/20~23_*.sql` | 동시성 시험 데이터와 세션 스크립트 |
| `tests/sql/30_gate.sql` | 게이트 세션(advisory lock을 잡고 러너가 종료할 때까지 대기) |
| `tests/sql/31_race_setup.sql` | 경쟁 시험 데이터(시작 version 고정) |
| `tests/sql/32~37_*.sql` | 경쟁 세션 스크립트: claim, version 갱신, 봉인, 완료, 늦은 실패, 두 번째 결과 저장. 결과를 `R|이름|값`으로 출력 |
| `tests/sql/38_terminal_guard.sql` | 종료 상태 보호 단일 세션 시험 12건 |
| `tests/sql/39_race_final.sql` | 경쟁 후 최종 DB 상태 확인 8건 |

## 경쟁 시험 (Phase 4C-2c)

각 경쟁은 실제 별도 PostgreSQL 세션(psql 프로세스)으로 실행하고, 수면 시간이 아니라 잠금 상태로 동기화한다.

1. 게이트 세션이 advisory lock을 잡는다.
2. 먼저 온 세션(holder)이 행을 갱신해 행 잠금을 잡은 채 게이트 lock을 기다린다.
3. 뒤에 온 세션(contender)을 시작하고, `pg_stat_activity`에서 해당 문장이 `wait_event_type = 'Lock'`으로 기다리는 것을 확인한다.
4. 러너가 게이트 세션을 `pg_terminate_backend`로 끝내면 holder가 COMMIT/ROLLBACK하고 contender가 READ COMMITTED 규칙대로 조건을 다시 평가한다.
5. 각 세션의 결과(`R|이름|값`)와 최종 DB 상태를 판정한다.

세션은 `lock_timeout 30s`, 러너는 잠금 대기 확인을 최대 20초 기다린다. 무한 대기가 생기면 FAIL로 끝난다.

| 시험 | 시작 상태 | 경쟁 | 기대 결과 |
|---|---|---|---|
| A lease | RL1 QUEUED·PENDING·version 0 | A claim(v1) → lease 만료(lease_until을 과거로) → B claim 후 보유, C는 SKIP LOCKED claim, 늦은 A가 v1으로 갱신 | C는 대기 없이 none, A는 B의 행 잠금을 기다린 뒤 0건, B는 v2, 최종 v2·lease 유효·claim 대상 아님 |
| B version(커밋) | OV1 version 7 | X·Y 모두 v7로 갱신, X가 먼저 잡고 COMMIT | X 1건, Y는 대기 후 0건, 최종 v8·X 값 |
| B version(롤백) | OV2 version 7 | 위와 같고 X가 ROLLBACK | Y는 대기 후 1건, 최종 v8·Y 값 |
| C 봉인 | PD_R DRAFT | 두 P06이 `state='DRAFT'` 조건부 봉인, 먼저 온 요청은 Simulation 접수 | 뒤 요청은 대기 후 0건, 접수 시도는 `uq_simulation_plan_id`, 원문·후보·사전 보존, 재봉인 0건 |
| D 완료 | TD_R RUNNING·SAVE_RESULT·POLLING·version 5 | 완료 worker(결과 INSERT + COMPLETED·DONE, 보유), 늦은 worker(FAILED 시도), 두 번째 결과 저장 | 늦은 worker는 대기 후 0건, 두 번째 결과는 PK 대기 후 23505, 최종 COMPLETED·DONE·v6, 결과 1건 |
| 종료 보호 | TD_C/TD_F/TD_U/TD_X 종료·DONE·version 3 | 조건부 복귀 갱신, 상태 유지한 dispatch_state 복귀, 결과 재저장 | 조건부 갱신 0건, dispatch 복귀는 `ck_simulation_dispatch_done`, 결과는 PK·ON CONFLICT로 보존 |

한계: CHECK는 한 행의 일관성만 본다. status까지 비종료로 되돌리는 **조건 없는** UPDATE(예: COMPLETED→RUNNING·POLLING)는 행 자체가 유효하므로 DB가 막지 않는다(2026-10-15 일회용 컨테이너에서 확인). 종료 보호는 `status IN ('QUEUED','RUNNING') AND version = ?` 조건부 갱신(애플리케이션 규칙)에 의존한다.

로컬 개발 DB와 기존 컨테이너·볼륨은 사용하거나 변경하지 않는다.
비정상 종료로 컨테이너가 남았다면 `docker ps -a --filter label=cultureplus.backend2.dbtest=true`로 확인 후 해당 이름으로 `docker rm -f`.

## 검증 기록

모두 운영·개발 DB가 아닌 일회용 컨테이너(tmpfs, `--rm`)에서 실행했다.

**2026-10-15 (C1~C5 반영, `tests/run-db-tests.ps1`, PostgreSQL 16.15, Docker 29.8.2)**
- 103/103 PASS, 종료 코드 0. B2 단독 적용 3, B1+B2 통합 7, 단일 세션 89, 동시성 4. 테스트 컨테이너 삭제 확인.
- 실제 Flyway 엔진(12.4.0, 임시 worktree의 일회용 테스트, 포트는 127.0.0.1 임의 포트): `b1`+`b2` 위치에서 5개 SUCCESS
  (`202610131726 → 202610141344 → 202610150136 → 202610150137 → 202610150138`), `validate` 통과, 재실행 시 0건.
- 미실행: JPA 매핑, 애플리케이션 트랜잭션.

**2026-10-15 (Phase 4C-2c 경쟁 시험 추가, PostgreSQL 16.15)**
- 143/143 PASS를 3회 연속 확인(종료 코드 0, 실행마다 새 컨테이너 생성·삭제). 기존 103건은 그대로 유지.
- 실패 검출 대조(저장소 밖 임시 복사본, 실행 후 삭제): version 조건 제거와 `SKIP LOCKED` 제거를 넣으면 8건 FAIL로 검출, 판정 수 143 유지.

이전 기록(구 초안 `V2_01~V2_03`, PostgreSQL 17.11, 2026-10-13): 63/63 PASS. 현재 스키마의 결과가 아니다.
