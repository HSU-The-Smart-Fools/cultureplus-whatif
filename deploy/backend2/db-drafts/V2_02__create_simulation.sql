-- [DRAFT] Backend2 소유 테이블: simulation (접수 snapshot + 상태 + DB worker 큐)
-- 기준: 통합설계서 v1.3 부록 D 3~5·8, CONTRACT.md v1.3 3~5·8장, openapi_v1.3.yaml
-- [TEMP] 표시는 팀 승인 전 임시안(C1~C4)이다. README.md 참조.

CREATE TABLE simulation (
    simulation_id                  varchar(100) NOT NULL,
    plan_id                        varchar(100) NOT NULL,
    idempotency_key                varchar(100) NOT NULL,
    -- 정규화 Public body의 SHA-256. 인코딩(hex 등)은 B1 CanonicalHasher 확정 전이라 형식 CHECK를 두지 않는다.
    public_request_hash            text         NOT NULL,
    -- [TEMP C3] 최초 P06 요청의 request_id. worker 실패 시 error.request_id 및 AI 요청 전파에 사용.
    request_id                     varchar(100) NOT NULL,

    normalized_request_jsonb       jsonb        NOT NULL,
    facility_snapshot_jsonb        jsonb        NOT NULL,
    accepted_response_jsonb        jsonb        NOT NULL,
    -- I03 재전송은 동일 payload여야 하므로 접수 후 변경하지 않는다.
    ai_request_jsonb               jsonb        NOT NULL,
    -- [TEMP C1] 접수 시 I02가 준 fallback_model_versions. FALLBACK 결과 검증에 사용. 빈 배열 = FALLBACK 불가.
    fallback_model_versions_jsonb  jsonb        NOT NULL,

    ai_job_id                      text,
    data_mode                      varchar(4)   NOT NULL,
    forecast_origin                date         NOT NULL,
    data_snapshot_id               text         NOT NULL,
    model_version                  text         NOT NULL,

    status                         varchar(12)  NOT NULL,
    progress                       smallint     NOT NULL,
    current_step                   varchar(12),
    -- [TEMP C2] Public status의 steps[] (Step 객체 배열). terminal에서 실패 단계를 보존한다.
    steps_jsonb                    jsonb        NOT NULL,
    error_jsonb                    jsonb,

    created_at                     timestamptz  NOT NULL,
    updated_at                     timestamptz  NOT NULL,
    deadline_at                    timestamptz  NOT NULL,

    -- [TEMP C4] 값만 정의. 상태와의 대응 규칙은 미확정이라 CHECK로 묶지 않는다.
    dispatch_state                 varchar(12)  NOT NULL,
    attempts                       integer      NOT NULL DEFAULT 0,
    -- 접수 시 현재 시각(즉시 실행 대상), 재시도 시 다음 실행 시각으로 갱신. NULL이면 claim 조건에서 영구 누락되므로 금지.
    next_attempt_at                timestamptz  NOT NULL DEFAULT now(),
    lease_until                    timestamptz,
    -- 낙관적 잠금 (JPA @Version)
    version                        bigint       NOT NULL DEFAULT 0,

    CONSTRAINT pk_simulation PRIMARY KEY (simulation_id),
    CONSTRAINT fk_simulation_plan FOREIGN KEY (plan_id) REFERENCES plan (plan_id),
    -- Plan 하나에 Simulation 하나
    CONSTRAINT uq_simulation_plan_id UNIQUE (plan_id),
    -- 동일 Idempotency-Key 중복 접수 방지 (MVP: 서비스 전체 범위)
    CONSTRAINT uq_simulation_idempotency_key UNIQUE (idempotency_key),
    -- 한 AI Job이 두 Simulation에 연결되지 않음 (NULL은 여러 건 허용)
    CONSTRAINT uq_simulation_ai_job_id UNIQUE (ai_job_id),

    -- openapi P06 Idempotency-Key 헤더 규칙
    CONSTRAINT ck_simulation_idempotency_key_format CHECK (idempotency_key ~ '^[A-Za-z0-9_-]{8,100}$'),
    CONSTRAINT ck_simulation_data_mode CHECK (data_mode IN ('MOCK', 'REAL')),
    CONSTRAINT ck_simulation_status CHECK (
        status IN ('QUEUED', 'RUNNING', 'COMPLETED', 'FALLBACK', 'UNSUPPORTED', 'FAILED')
    ),
    CONSTRAINT ck_simulation_current_step CHECK (
        current_step IS NULL OR current_step IN ('DISPATCH', 'PREDICT', 'SAVE_RESULT')
    ),
    CONSTRAINT ck_simulation_progress_range CHECK (progress BETWEEN 0 AND 100),
    -- 결과 저장 후에만 progress=100. 진행 중·실패는 0~99 유지.
    CONSTRAINT ck_simulation_progress_completion CHECK (
        (status IN ('COMPLETED', 'FALLBACK')) = (progress = 100)
    ),
    -- terminal 상태에서는 current_step=null
    CONSTRAINT ck_simulation_terminal_step CHECK (
        status IN ('QUEUED', 'RUNNING') OR current_step IS NULL
    ),
    -- 완료 계열은 error=null, FAILED는 원인 보존
    CONSTRAINT ck_simulation_completed_no_error CHECK (
        status NOT IN ('COMPLETED', 'FALLBACK') OR error_jsonb IS NULL
    ),
    CONSTRAINT ck_simulation_failed_has_error CHECK (
        status <> 'FAILED' OR error_jsonb IS NOT NULL
    ),
    CONSTRAINT ck_simulation_dispatch_state CHECK (
        dispatch_state IN ('PENDING', 'IN_PROGRESS', 'DONE')
    ),
    CONSTRAINT ck_simulation_attempts CHECK (attempts >= 0),
    CONSTRAINT ck_simulation_version CHECK (version >= 0),
    CONSTRAINT ck_simulation_timestamps CHECK (updated_at >= created_at AND deadline_at >= created_at),

    CONSTRAINT ck_simulation_normalized_request_type CHECK (jsonb_typeof(normalized_request_jsonb) = 'object'),
    CONSTRAINT ck_simulation_facility_snapshot_type CHECK (jsonb_typeof(facility_snapshot_jsonb) = 'object'),
    CONSTRAINT ck_simulation_accepted_response_type CHECK (jsonb_typeof(accepted_response_jsonb) = 'object'),
    CONSTRAINT ck_simulation_ai_request_type CHECK (jsonb_typeof(ai_request_jsonb) = 'object'),
    CONSTRAINT ck_simulation_fallback_versions_type CHECK (jsonb_typeof(fallback_model_versions_jsonb) = 'array'),
    CONSTRAINT ck_simulation_steps_type CHECK (jsonb_typeof(steps_jsonb) = 'array'),
    CONSTRAINT ck_simulation_error_type CHECK (error_jsonb IS NULL OR jsonb_typeof(error_jsonb) = 'object')
);

-- Worker claim: 비종료 작업 중 재시도 시각이 된 것 (FOR UPDATE SKIP LOCKED와 함께 사용)
CREATE INDEX ix_simulation_claim
    ON simulation (next_attempt_at)
    WHERE status IN ('QUEUED', 'RUNNING');

-- Deadline 초과 작업 탐지
CREATE INDEX ix_simulation_deadline
    ON simulation (deadline_at)
    WHERE status IN ('QUEUED', 'RUNNING');
