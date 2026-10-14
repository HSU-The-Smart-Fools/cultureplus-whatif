-- Backend1 소유. 파일 이름 규칙: V{yyyyMMddHHmm}__b1_{설명}.sql (README 4장).
CREATE TABLE facility_master (
    facility_id            VARCHAR(100) PRIMARY KEY,
    cultureplus_poi_id     VARCHAR(100) UNIQUE,          -- Culture+ 원천 시설 식별값(형식 확인 전 null 허용)
    name                   VARCHAR(500) NOT NULL,
    aliases                JSONB        NOT NULL DEFAULT '[]'::jsonb,
    facility_type          VARCHAR(30)  NOT NULL,
    region                 VARCHAR(100),
    address                VARCHAR(500),
    lat                    DOUBLE PRECISION,
    lon                    DOUBLE PRECISION,
    indoor_outdoor         VARCHAR(10),
    supported              BOOLEAN      NOT NULL DEFAULT FALSE,
    coverage_start_date    DATE,
    coverage_end_date      DATE,
    active                 BOOLEAN      NOT NULL DEFAULT TRUE,   -- 삭제 대신 비활성
    created_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE facility_event_map (
    id                     BIGSERIAL PRIMARY KEY,
    source_event_id        VARCHAR(200) NOT NULL,              -- 서울시 문화행사 ID
    source_place_name      VARCHAR(500),
    facility_id            VARCHAR(100) NOT NULL REFERENCES facility_master(facility_id),  -- B1 내부 FK는 허용
    match_evidence         JSONB        NOT NULL DEFAULT '{}'::jsonb,  -- 명칭·주소·좌표·기간 근거
    approval_status        VARCHAR(20)  NOT NULL DEFAULT 'CANDIDATE',  -- CANDIDATE | APPROVED | REJECTED
    approved_by            VARCHAR(100),
    approved_at            TIMESTAMPTZ,
    UNIQUE (source_event_id, facility_id)
);

INSERT INTO facility_master (facility_id, name, facility_type, region, indoor_outdoor, supported)
VALUES ('FAC_DEMO_001', '가상 데모 문화전시관', 'EXHIBITION_HALL', 'DEMO', 'INDOOR', TRUE);
