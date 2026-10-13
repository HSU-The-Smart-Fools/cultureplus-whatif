# v1.2 → v1.3 변경 비교

## A. v1.3 1차 수정(Word, 2026-10-12 오후)에서 바뀐 것

| 항목 | v1.2 | v1.3 |
|---|---|---|
| Before 정의 | 비교 가능한 과거 기준 방문수준(method=MOCK_FIXTURE, 자유 문자열 selection_rule) | 같은 모델에서 신규 프로그램만 제외한 예측(MODEL_WITHOUT_PROGRAM) |
| 비교 종류 | REFERENCE_BASELINE | MODEL_SCENARIO_DIFFERENCE, is_causal_effect=false 유지 |
| is_counterfactual | false 고정 | true 고정(모델상 가상 조건) |
| 아키텍처·처리 흐름 그림 | 단순 블록도 | DB worker·저장 후 완료·AWS Lightsail·오프라인 데이터 준비 반영 |
| 배포 | 호스팅 미정 | Cloudflare Pages + AWS Lightsail(서울) Docker Compose |
| 6.1 HTTP 표 | 부록 D와 불일치 | 부록 D와 일치 |

## B. 이번 검토에서 새로 보완한 것

| 영역 | 보완 내용 | 반영 위치 |
|---|---|---|
| 계약 불일치 | Word의 Before 값을 openapi YAML/JSON·fixture·검사·문서에 반영. contract_version 1.3.0, MOCK 모델 mock_fixture_1.3 | openapi_v1.3.*, examples, tests |
| 해석 정확성 | is_counterfactual 옆에 counterfactual_basis=MODEL_CONDITIONAL 추가. “프로그램 기여분만 남는다” 표현을 “같은 모델에서 프로그램 조건 유무에 따른 예측 차이, 순증·인과 아님”으로 교체. MODEL_CONDITIONAL_DIFFERENCE 해석 제한 코드 추가 | Baseline 스키마, CONTRACT 6A, Word 8.4·부록 D |
| 점추정 | target_definition.point_estimate_type 추가(MEAN/MEDIAN/MOCK_FIXED/UNSPECIFIED). “중앙값” 표현을 점추정으로 교체 | TargetDefinition, Word 2.3·8.4 |
| 증감률 범위 | Before 불확실성을 반영하지 않는 “참고 범위”로만 표시, 예측구간이라 부르지 않음 | CONTRACT 6A, Word 8.4 |
| 제외/유지 특징 | feature_group(NEW_PROGRAM / FACILITY_PROFILE / CALENDAR / HORIZON / KNOWN_CONCURRENT_EVENTS / MOCK_FIXTURE)을 applied_features에 필수로 추가. NEW_PROGRAM만 제외 | AppliedFeature, CONTRACT 6A, Word 부록 D 6 |
| Before 예측 가능성 | baseline.validation_status, provenance 추가. REAL은 VALIDATED일 때만 수치, 아니면 NOT_RUN + null + reason. 판정 기준값은 AI/Data 결정 사항으로 남김 | Baseline, CONTRACT 6A |
| 미반영 입력 | REAL에서 NEW_PROGRAM 특징 미적용이면 REUSED_WITH_PROGRAM, Before=After, 차이 0. MOCK에는 미적용 | ScenarioRun, 검사 스크립트 |
| 같은 모델 검증 | scenario_runs(WITH/WITHOUT 각 1건: model_version, snapshot, forecast_origin, feature_set_version, 대상 주차, 제외 그룹) 추가. B2가 응답 필드만으로 검증 | ScenarioRun, CONTRACT 6A 검증표 |
| FALLBACK 버전 | executed_model_version 추가(선택 모델 model_version과 분리), I02 응답에 fallback_model_versions 추가 | PredictionPayload, SimulationResult, AIValidateResponse |
| null 일관성 | Before null이면 주·기간 차이 모두 null + BASELINE_UNAVAILABLE, unavailable_metrics에 baseline | CONTRACT 6, 검사 스크립트 |
| MOCK 표현 | baseline.provenance=MOCK, validation_status=NOT_EVALUATED, point_estimate_type=MOCK_FIXED, limitations 문구 “모델 예측이나 검증 결과가 아님” | fixtures 11/17 |
| 처리 경로 fixture | 25(Before 미제공), 26(FALLBACK) MOCK 변형, 27(휴무일 입력) 추가. 24 → 27개 | examples, fixture_manifest |
| 검사 | 부정 사례 5 → 21개, 스키마 거절 사례 추가, YAML·JSON 일치 검사, 구버전 jsonschema RefResolver 제거 | tests/check_contract.py |
| 인수 기준 | E14a~E14d, E26, E27 추가 | ACCEPTANCE.md |
| 휴무일 지정 | operating_schedule.closed_dates(선택, 날짜 배열) 추가. 실제 운영일 = 기간 ∩ 요일 − 휴무일 − 검증된 시설 휴관. 정규화 형태(NormalizedSchedule)에서는 필수 [] | Schedule·NormalizedSchedule, CONTRACT 1, examples/27, 검사 |
| 백엔드 분배 | B1 = 기준 데이터 + 상태 없는 부품(입력 검증기·해시·AI 클라이언트·AI 결과 검증기·공통 오류), B2 = 상태를 가진 실행 흐름(Plan·접수·worker·상태/결과·배포). 업무량 약 15:85 → 약 50:50, Gradle 모듈·인터페이스로 코드 충돌 방지. API 소유(P01~P03 B1, P04~P08 B2)는 그대로 | CONTRACT 4·9, Word 4.1·9.3·부록 D 4·8·9, 아키텍처 그림 |

## 유지한 것

Public 8개 / Internal 5개 + Health 경로와 메서드, B1/B2 단일 Spring 모듈, FastAPI 별도 서비스, PostgreSQL 저장 경계, DRAFT→SEALED, Idempotency-Key, DB worker 복구, 저장 후 COMPLETED 공개, Mock 공통 시나리오와 수치(17,200 → 19,900), HTTP 오류 매핑, 기존 Backend2 코드 폐기 방침.

## Breaking change (구현 영향)

- SimulationResult·PredictionPayload: `executed_model_version`, `scenario_runs` 필수 추가. `baseline` 필드 구성 변경.
- AIValidateResponse: `fallback_model_versions` 필수 추가(Public ValidationResponse는 변경 없음).
- AppliedFeature: `feature_group` 필수 추가.
- TargetDefinition: `point_estimate_type` 필수 추가.
- NormalizedScenario(내부 요청·결과 plan.scenario)의 operating_schedule: `closed_dates` 필수(Public 입력에서는 선택).
- Comparison.comparison_type 값 변경.
v1.2 fixture와 DTO는 v1.3 검사에서 거절되므로 함께 쓰지 않는다.
