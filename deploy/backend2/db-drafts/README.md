# Backend2 DB 마이그레이션 초안 (v1.3)

> **초안이다.** Flyway 실행 경로가 아니며 애플리케이션이 읽지 않는다.
> B1 Gradle 골격과 아래 선행조건이 해결되면 `simulation` 모듈의 Flyway 위치로 옮긴다.

기준: 통합설계서 v1.3(2026-10-12) 부록 D 2~8, 계약 패키지 v1.3 `CONTRACT.md` 2~8장, `openapi_v1.3.yaml`.
구버전(v0.1 Persona/A·B·C, v1.2) 계약과 기존 Backend2 코드는 사용하지 않았다.

## 파일

| 파일 | 목적 |
|---|---|
| `V2_01__create_plan.sql` | 기획안 원문·설명 속성 후보·확정 Scenario. DRAFT → SEALED |
| `V2_02__create_simulation.sql` | 접수 snapshot, Public 상태, DB worker 큐(lease·재시도·deadline), 낙관적 잠금 |
| `V2_03__create_simulation_result.sql` | 검증된 결과 영구 저장. P08은 `public_result_jsonb`를 그대로 반환 |

관계: `plan 1 ── 0..1 simulation 1 ── 0..1 simulation_result`

B1(`facility_master`, `facility_event_map`)·AI(`ai_job`, manifest) 테이블은 만들지 않고 FK도 걸지 않는다.
시설 정보는 Gateway로 받아 `simulation.facility_snapshot_jsonb`에 저장한다.

## 계약상 확정 사항 (명세 근거)

- 테이블·컬럼 이름: 부록 D 8 / CONTRACT 8의 목록 그대로.
- `simulation.plan_id` FK + UNIQUE → Plan 하나에 Simulation 하나 (SEALED Plan 재사용은 409 PLAN_ALREADY_USED).
- `simulation.idempotency_key` UNIQUE → 동시 POST 중 한 건만 접수. 키 형식 `^[A-Za-z0-9_-]{8,100}$`(openapi P06 헤더).
- `simulation.ai_job_id` nullable UNIQUE → I03 수락 즉시 저장, 재시작 시 I04부터 복구.
- `simulation_result.simulation_id` PK = FK → Simulation 하나에 Result 하나.
- 상태 6개(QUEUED/RUNNING/COMPLETED/FALLBACK/UNSUPPORTED/FAILED), 단계 3개(DISPATCH/PREDICT/SAVE_RESULT), data_mode MOCK/REAL.
- `forecast_origin`은 `date`(openapi `format: date`, 서울 날짜). 시각 컬럼은 `timestamptz`.
- 결과 저장 후에만 progress=100, terminal에서 current_step=null, 완료 계열 error=null.
- `version` 컬럼으로 낙관적 잠금. 늦은 worker는 `WHERE version=? AND status IN ('QUEUED','RUNNING')`로 0건 갱신.
- 결과 INSERT와 COMPLETED/FALLBACK 전환은 한 트랜잭션 (애플리케이션 책임, DB는 PK=FK로 중복만 차단).

## 구현상 권장으로 추가한 제약 (명세에 직접 없음)

- 일관성 CHECK: `ck_plan_sealed`, `ck_plan_draft_structure`, `ck_simulation_progress_completion`, `ck_simulation_terminal_step`,
  `ck_simulation_completed_no_error`, `ck_simulation_failed_has_error`, JSONB 타입(object/array) CHECK.
- 부분 인덱스 `ix_simulation_claim(next_attempt_at)`, `ix_simulation_deadline(deadline_at)` — `WHERE status IN ('QUEUED','RUNNING')`.
- 길이: ID는 openapi `maxLength 100` → `varchar(100)`. 길이 제한이 없는 `ai_job_id`·`data_snapshot_id`·`model_version`·해시는 `text`.
- `ON DELETE`는 기본(RESTRICT). MVP에 삭제/TTL 없음.

## 구현상 결정 (계약에 nullability 규정 없음, 계약과 충돌 없음)

- **`next_attempt_at timestamptz NOT NULL DEFAULT now()`**
  - 접수 INSERT에서 생략하면 현재 시각(트랜잭션 시작 시각) → 즉시 claim 대상.
  - 재시도 시 백오프(2/4/8초, 최대 10초, deadline 상한) 후 시각으로 갱신.
  - worker 조건: `status IN ('QUEUED','RUNNING') AND next_attempt_at <= now() AND (lease_until IS NULL OR lease_until < now())`
    → terminal 작업은 status 조건으로 제외되므로 값을 지우지 않아도 된다.
  - 이유: nullable이면 `NULL <= now()`가 참이 아니어서 값을 빠뜨린 QUEUED 작업이 영구 누락된다.
  - 근거: CONTRACT 4 "simulation 테이블의 dispatch_state, next_attempt_at, attempts, lease_until과 version을 큐로 사용", 재시도 간격 규정.

## 임시 결정 (팀 승인 전, `[TEMP]`)

| ID | 반영 | 이유 | 계약 영향 |
|---|---|---|---|
| C1 | `fallback_model_versions_jsonb jsonb NOT NULL` (배열) | CONTRACT 5: "Spring은 이 목록을 simulation에 저장해 결과 검증에 쓴다"는데 8장 컬럼 목록에 없음 | 8장 컬럼 목록에 추가 필요. 계약 의미와 충돌 없음. openapi에서 I02의 이 필드는 required·배열이고 "비어 있으면 FALLBACK 불가"이므로 빈 배열 `[]`을 그대로 저장한다(NULL과 구분, 시험 확인) |
| C2 | `steps_jsonb jsonb NOT NULL` (Step 배열) | terminal에서 current_step=null이라 실패 단계(fixture 23)를 재구성 불가 | 컬럼 추가. `current_step`과 값이 어긋나지 않게 애플리케이션이 함께 갱신해야 함 |
| C3 | `request_id varchar(100) NOT NULL` | worker 실패의 `error.request_id`(필수)를 채울 원 요청 ID 보존 | 컬럼 추가. **어느 request_id를 넣을지(최초 P06 vs 조회한 P07 요청)는 계약에 없음 — 확인 필요** |
| C4 | `dispatch_state` ∈ PENDING / IN_PROGRESS / DONE (CHECK만) | 컬럼 이름만 있고 값 미정의 | 값만 제한. status·lease와의 대응 규칙은 정하지 않았고 claim 인덱스도 status 기준. 내부 값이며 Public 상태(6개 외 추가 금지)로 노출하면 안 됨 |

## 실제 Flyway 적용 전 선행조건

1. **B1 Gradle 골격·Flyway 의존성**: 마이그레이션 위치(`simulation` 모듈 resources)와 Flyway 설정 확정.
2. **C1~C4 팀 승인**: 승인 내용에 따라 컬럼·CHECK 수정. CONTRACT 8장 / 부록 D 8 갱신.
3. **C5 미확정**: P04 없이 바로 SEALED가 되는 Plan의 `structure_input_jsonb`/`attributes_jsonb`/`dictionary_version` NULL 허용(초안은 SEALED에서 NULL 허용, DRAFT는 NOT NULL).
4. **`public_request_hash` 인코딩**: B1 CanonicalHasher 확정 후 형식 CHECK(예: hex 64자) 추가 여부 결정.
5. **Flyway 버전 순서**: B1 `V1_xx`, B2 `V2_xx`. B2 적용 후 B1이 새 V1을 추가하면 기본 설정에서 순서 오류가 날 수 있음 → `outOfOrder` 또는 버전 운용 규칙을 B1과 합의.
6. **UNSUPPORTED의 error 필수 여부**: 계약은 UNSUPPORTED_TARGET_WEEK 등 원인 보존을 언급하지만 error 필수 여부는 명시하지 않음. 초안은 FAILED만 error 필수.
7. **ID 발급 형식**(`SIM_`/`PLN_` 접두어 등)과 `poll_after_ms` 저장 여부는 미확정(현재 스키마 영향 없음).

(해결됨) `next_attempt_at` NULL 누락 문제 → 위 "구현상 결정" 참조.

## 검증 기록

운영·개발 DB(`cultureplus`)가 아닌 임시 컨테이너(`postgres:17-alpine`, 포트 미공개, tmpfs, `--rm`)에서 실행했다.

**2026-10-12 (초안)**
- 세 파일 순서대로 `ON_ERROR_STOP=1` 적용 성공. PK 3 / FK 2 / UNIQUE 3, 부분 인덱스 2 생성.
- 제약 시험 26건 통과(중복·FK·상태 CHECK·늦은 worker 0건 갱신·결과+완료 한 트랜잭션·claim 쿼리의 `ix_simulation_claim` 사용).

**2026-10-13 (next_attempt_at NOT NULL DEFAULT 반영 후)**
- 수정 SQL을 새 DB 2개에 적용 성공.
- 접수: next_attempt_at 생략 시 DEFAULT로 채워짐, 명시적 NULL 거절, fallback `[]` 저장, fallback NULL·비배열 거절.
- claim/lease: 접수 직후 claim 대상, lease 보유 중 제외, lease 만료 시 재획득, 재시도 시각 전 제외·도래 후 포함, terminal 제외.
- 상태 전이: QUEUED→RUNNING→RUNNING(SAVE_RESULT, 99)→COMPLETED, QUEUED→FALLBACK, QUEUED→FAILED, RUNNING→UNSUPPORTED 모두 허용(CHECK 상호 충돌 없음).
- 원자성: 결과 INSERT 실패 트랜잭션에서 COMPLETED 갱신도 롤백되어 RUNNING·progress 99 유지.
- 동시성(세션 2개): `FOR UPDATE SKIP LOCKED` 동시 claim이 서로 다른 작업을 획득. 같은 Idempotency-Key 동시 INSERT는 1건만 저장되고 후행 요청은 23505.
- 미실행: 실제 Flyway 실행, JPA 매핑 검증, 애플리케이션 수준의 충돌 후 재조회 로직.
