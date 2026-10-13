# v1.3 검사 기록

검사일: 2026-10-12. 환경: Python 3.13.16, openapi-spec-validator 0.9.0, openapi-schema-validator 0.9.0, jsonschema 4.26.0, PyYAML 6.0.3.

실행 명령: `python tests/check_contract.py` (종료 코드 0)

```
PASS schema: 27 fixtures valid
PASS fixtures: IDs, versions, arithmetic, Before/After invariants (11, 17, 25, 26)
PASS closed_dates: excluded from program_operating_days (examples/27)
PASS negative: 21 invalid results rejected; REAL-shaped valid and Before=After cases accepted
PASS schema rejects: unknown/enum/null on input; old v1.2 baseline values; missing scenario_runs/fallback list; duplicate/bad closed_dates; normalized schedule without closed_dates
PASS operations: 8 Public + 5 Internal + Health
PASS: OpenAPI 3.0.3, 27 fixtures, 14 operations, Before/After invariants, 21 negative cases
```

## 실행해서 통과한 항목

| 구분 | 내용 |
|---|---|
| OpenAPI 문법 | openapi_v1.3.json을 OpenAPI 3.0.3 검증기로 검사. openapi_v1.3.yaml과 JSON의 내용 일치 확인 |
| JSON Schema | 27개 fixture를 fixture_manifest.json의 스키마로 검사(필수·nullable·type·Enum·format·추가 키 금지) |
| Operation | P01~P08, I01~I05, H01 operationId 14개가 정확히 존재 |
| 교차 일치 | I02(13)·I03 요청(14)·결과(11/17/25/26)의 simulation_id·forecast_origin·data_mode·model_version·data_snapshot_id. Public 결과 11의 예측 필드가 AI 결과 17과 값까지 같음(B2가 수치를 바꾸지 않음) |
| 산술 | 주별·기간 합계, 차이, 변화율(소수 둘째 자리, 허용오차 0.01), 0 기준값, 구간 양쪽 null/수치, lower ≤ estimate ≤ upper |
| 주차 | 중복·정렬, 7일 이내, 요청기간 교집합, 운영일 목록(휴무일 제외), 운영일 0 주차 금지 |
| Before/After | scenario_runs 2건, 같은 모델·snapshot·기준일·특징 버전·주차, 제외 그룹, NOT_RUN 시 Before·차이 null+BASELINE_UNAVAILABLE, REUSED 시 Before=After, MOCK 표시, REAL에서 VALIDATED 요구, REAL에서 NEW_PROGRAM 미적용 시 Before=After 요구 |
| 모델 버전 | COMPLETED는 executed=선택 모델, FALLBACK은 I02 fallback 목록 안 + 사유 필수 |
| 부정 사례 21개 | 합계 오염, 한쪽 구간, 인과 플래그, 주차 중복, Before의 다른 모델/snapshot/기준일/주차/제외 그룹 누락, 잘못된 method, Before null인데 차이 수치, Before null인데 주별 값, COMPLETED인데 다른 실행 모델, FALLBACK 사유 없음, 허용 안 된 FALLBACK 모델, MOCK이 VALIDATED 주장, REAL Before 미검증, REAL에 MOCK_FIXED, REAL 미적용인데 Before≠After, 해석 제한 코드 누락, 휴무일이 운영일에 남음 → 모두 거절됨 |
| 스키마 거절 | 입력: data_mode 추가, 잘못된 event_type, fee:null, plan_version=0. 결과: is_counterfactual=false, method=MOCK_FIXTURE, comparison_type=REFERENCE_BASELINE, validation_status=null, scenario_runs 누락/1건, AI 검증 응답의 fallback_model_versions 누락, closed_dates 중복·형식 오류, 내부 요청의 closed_dates 누락 → 모두 거절됨 |
| 구버전 호환 | v1.2의 examples/11을 v1.3 스키마로 검사하면 14개 오류로 거절됨(구버전 fixture 혼용 방지) |

검사 스크립트의 REAL 관련 규칙은 MOCK 결과를 테스트 안에서 REAL 형태로 바꾼 객체로 시험했다. 이 객체는 fixture가 아니며 실제 REAL 데이터를 뜻하지 않는다.

## Word 문서 대조 (수동 스크립트, 실행함)

통합설계서 v1.3 DOCX 본문을 텍스트로 추출해 확인했다. 구버전 값(REFERENCE_BASELINE, is_counterfactual=false, mock_fixture_1.2, openapi_v1.2, fixture 24개)은 0건이었다. 문서에 쓴 Enum·필드명(MODEL_WITHOUT_PROGRAM, EXCLUDE_NEW_PROGRAM, MODEL_CONDITIONAL, MODEL_SCENARIO_DIFFERENCE, scenario_runs, executed_model_version, fallback_model_versions, feature_set_version, point_estimate_type, feature group 6종 등)은 모두 openapi_v1.3에 존재했다. “중앙값”·“증감률 예측구간”·“순증”은 모두 부정·제한 문맥에서만 쓰였다. DOCX는 PDF로 렌더링해 표·코드 예시 배치를 눈으로 확인했다.

## 미실행 (통과로 주장하지 않음)

- Spring Boot·FastAPI 실제 실행, HTTP E2E(ACCEPTANCE.md E01~E27 전부 NOT_RUN)
- DB 경쟁 요청, worker lease·재시작 복구, 네트워크 응답 유실, DB 저장 실패 주입
- AI 모델이 실제로 NEW_PROGRAM 그룹만 바꿔 두 번 계산하는지(E26), Before 검증 기준과 오차, 예측구간 포함률
- Culture+ 실데이터 컬럼·주차 경계·제공 범위 검수
- Frontend 화면 문구 점검(E27), 휴무일 서버 처리(E28: 기간 밖 날짜 오류, 운영 요일 아닌 날짜 경고)

이 항목들은 서버 코드·모델·실데이터가 이 작업에 포함되지 않아 실행할 수 없었다.
