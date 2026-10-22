-- [DRAFT] Backend2 소유 테이블: plan
-- 기준: 통합설계서 v1.3 부록 D 2·8, CONTRACT.md v1.3 2·8장, openapi_v1.3.yaml, B1·B2 합의 C5 (CONTRACT 1.3.1 반영 전)
-- 파일 이름 규칙: V{yyyyMMddHHmm}__b2_{설명}.sql. 실제 Flyway 위치로 옮기기 전 README.md의 선행조건을 확인한다.

CREATE TABLE plan (
    plan_id                varchar(100) NOT NULL,
    -- API의 plan_version. 수정 API가 없어 항상 1이며 낙관적 잠금 컬럼이 아니다.
    version                integer      NOT NULL,
    state                  varchar(10)  NOT NULL,
    -- P04 원문 세 필드(StructureRequest). P04 없이 P06으로 바로 SEALED를 만들면 NULL (C5).
    structure_input_jsonb  jsonb,
    -- P04 후보 Attribute[] (status=SUGGESTED). P04 없이 바로 SEALED를 만들면 [] (C5).
    attributes_jsonb       jsonb        NOT NULL DEFAULT '[]'::jsonb,
    -- structure_input_jsonb와 함께 NULL이거나 함께 NOT NULL (C5).
    dictionary_version     varchar(100),
    -- P06이 확정한 NormalizedScenario (confirmed_attributes는 ID 배열). DRAFT에서는 NULL.
    scenario_jsonb         jsonb,
    created_at             timestamptz  NOT NULL,
    sealed_at              timestamptz,

    CONSTRAINT pk_plan PRIMARY KEY (plan_id),
    CONSTRAINT ck_plan_version CHECK (version >= 1),
    CONSTRAINT ck_plan_state CHECK (state IN ('DRAFT', 'SEALED')),

    -- DRAFT는 P04에서만 생성되며 원문·사전 버전을 저장한다(후보는 컬럼 NOT NULL).
    CONSTRAINT ck_plan_draft_structure CHECK (
        state <> 'DRAFT'
        OR (structure_input_jsonb IS NOT NULL AND dictionary_version IS NOT NULL)
    ),
    -- SEALED는 확정 Scenario와 봉인 시각을 가진다. DRAFT는 둘 다 없다.
    CONSTRAINT ck_plan_sealed CHECK (
        (state = 'SEALED' AND sealed_at IS NOT NULL AND scenario_jsonb IS NOT NULL)
        OR (state = 'DRAFT' AND sealed_at IS NULL AND scenario_jsonb IS NULL)
    ),
    CONSTRAINT ck_plan_sealed_after_created CHECK (sealed_at IS NULL OR sealed_at >= created_at),

    -- 원문과 사전 버전은 함께 NULL이거나 함께 NOT NULL (C5).
    CONSTRAINT ck_plan_structure_pair CHECK ((structure_input_jsonb IS NULL) = (dictionary_version IS NULL)),
    -- 원문이 없는 Plan(P04 없이 바로 SEALED)은 후보가 빈 배열이다 (C5).
    CONSTRAINT ck_plan_no_structure_empty_attributes CHECK (
        structure_input_jsonb IS NOT NULL OR attributes_jsonb = '[]'::jsonb
    ),

    CONSTRAINT ck_plan_structure_input_type CHECK (structure_input_jsonb IS NULL OR jsonb_typeof(structure_input_jsonb) = 'object'),
    CONSTRAINT ck_plan_attributes_type CHECK (jsonb_typeof(attributes_jsonb) = 'array'),
    CONSTRAINT ck_plan_scenario_type CHECK (scenario_jsonb IS NULL OR jsonb_typeof(scenario_jsonb) = 'object')
);
