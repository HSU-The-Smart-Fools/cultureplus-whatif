-- Backend1 소유. 과거 관측 자료 coverage는 2025-01-01~2025-12-31만 허용한다(CONTRACT 7장).
-- Java 쪽 같은 규칙: com.whatif.facility.catalog.Coverage. 범위가 바뀌면 이 파일은 고치지 말고 새 타임스탬프 버전 파일로 제약을 교체한다.
-- MOCK(FAC_DEMO_001)은 coverage가 NULL이라 통과한다.
ALTER TABLE facility_master
    ADD CONSTRAINT ck_facility_coverage_2025 CHECK (
        (coverage_start_date IS NULL OR coverage_start_date BETWEEN DATE '2025-01-01' AND DATE '2025-12-31')
        AND (coverage_end_date IS NULL OR coverage_end_date BETWEEN DATE '2025-01-01' AND DATE '2025-12-31')
    );

ALTER TABLE facility_master
    ADD CONSTRAINT ck_facility_coverage_order CHECK (
        coverage_start_date IS NULL OR coverage_end_date IS NULL OR coverage_start_date <= coverage_end_date
    );
