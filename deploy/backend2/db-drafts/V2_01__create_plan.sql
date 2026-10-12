-- [DRAFT] Backend2 소유 테이블: plan
-- 기준: 통합설계서 v1.3 부록 D 2·8, CONTRACT.md v1.3 2·8장, openapi_v1.3.yaml
-- 실제 Flyway 위치로 옮기기 전 README.md의 선행조건을 확인한다.

CREATE TABLE plan (
    plan_id                varchar(100) NOT NULL,
    -- API의 plan_version. 수정 API가 없어 항상 1이며 낙관적 잠금 컬럼이 아니다.
    version                integer      NOT NULL,
    state                  varchar(10)  NOT NULL,
    -- P04 원문 세 필드(StructureRequest). P04 없이 P06으로 바로 SEALED 생성 시 NULL 허용 여부는 미확정(C5).
    structure_input_jsonb  jsonb,
    -- P04 후보 Attribute[] (status=SUGGESTED)
    attributes_jsonb       jsonb,
    dictionary_version     varchar(100),
    -- P06이 확정한 NormalizedScenario (confirmed_attributes는 ID 배열)
    scenario_jsonb         jsonb,
    created_at             timestamptz  NOT NULL,
    sealed_at              timestamptz,

    CONSTRAINT pk_plan PRIMARY KEY (plan_id),
    CONSTRAINT ck_plan_version CHECK (version >= 1),
    CONSTRAINT ck_plan_state CHECK (state IN ('DRAFT', 'SEALED')),

    -- DRAFT는 P04에서만 생성되며 원문·후보·사전 버전을 저장한다.
    CONSTRAINT ck_plan_draft_structure CHECK (
        state <> 'DRAFT'
        OR (structure_input_jsonb IS NOT NULL AND attributes_jsonb IS NOT NULL AND dictionary_version IS NOT NULL)
    ),
    -- SEALED는 확정 Scenario와 봉인 시각을 가진다. DRAFT는 봉인 시각이 없다.
    CONSTRAINT ck_plan_sealed CHECK (
        (state = 'SEALED' AND sealed_at IS NOT NULL AND scenario_jsonb IS NOT NULL)
        OR (state = 'DRAFT' AND sealed_at IS NULL)
    ),
    CONSTRAINT ck_plan_sealed_after_created CHECK (sealed_at IS NULL OR sealed_at >= created_at),

    CONSTRAINT ck_plan_structure_input_type CHECK (structure_input_jsonb IS NULL OR jsonb_typeof(structure_input_jsonb) = 'object'),
    CONSTRAINT ck_plan_attributes_type CHECK (attributes_jsonb IS NULL OR jsonb_typeof(attributes_jsonb) = 'array'),
    CONSTRAINT ck_plan_scenario_type CHECK (scenario_jsonb IS NULL OR jsonb_typeof(scenario_jsonb) = 'object')
);
