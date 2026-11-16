# Public 결과 1.3 / 1.4 Backend 계약

기존 P01~P08 URL·요청·DB 스키마를 유지한다. 결과 버전은 1.3.0 또는 1.4.0이며, 서비스 문서 버전1.3.1과 혼동하지 않는다.

## 스키마와 선택

- 1.3.0: 기존 `backend/docs/contract/openapi_v1.3.json`의 SimulationResult를 그대로 사용한다. 기존 계약 파일은 변경하지 않았다.
- 1.4.0: `backend/backend2/simulation/src/main/resources/contract/public-result-1.4.json`의 SimulationResult. 독립적인 components.schemas 사전이며 paths를 갖춘 완전한 OpenAPI 문서는 아니다. 모든 $ref는 같은 파일 안에서 해소한다.
- FACILITY_INFLOW+CULTUREPLUS_WEEK는1.3.0이다. OFFICIAL_ATTENDANCE+REQUEST_RELATIVE_7_DAY_OPERATING_DAYS는 명시적 생성 승인 시1.4.0이다. 알 수 없는 조합은 실패한다.
- 기존 Fixture에1.4 생성 설정을 켜도1.3.0 응답 그대로다. MOCK을REAL로 바꾸거나 숫자를 재생성하지 않는다.

PublicResultComposer는 검증된 AI 결과의21키와 저장된 Plan/시설 snapshot을 조합한27키 응답을 만든다. 버전 외의 예측값·미반영 문구·근거를 새로 생성하지 않는다. PublicResultContract가 최종 형태와 공식 지표의 창/집계/비율을 검사한다.

## 생성 설정과 복원

`WHATIF_PUBLIC_RESULT_V14_ENABLED=false`가 기본이다. Spring property는 `whatif.simulation.public-result-v14-enabled`. 명시적으로 true를 주면 Worker가 검증된 공식 결과를1.4.0으로 생성·저장할 수 있다. 이 설정은 AI 서버 선택, Manifest 승인, I03 재전송을 허용하는 설정이 아니다. Phase2의 안전 조건은 그대로다.

결과는 기존 `simulation_result.public_result_jsonb`에 저장한다. I05 원문은 기존 ai_result_jsonb에 저장한다. 결과 INSERT와 COMPLETED 전환의 TransactionTemplate·version/deadline 조건을 재사용한다. DB migration은 없다.

P08은 저장 JSON의 contract_version으로 검사한 뒤 해당 JSON을 반환한다. 현재 생성 flag/모델/Manifest로 옛 결과를 다시 계산하거나 버전을 바꾸지 않는다. flag를 끈 뒤에도 이미 저장된1.4.0 결과는1.4.0으로 반환한다. 모르는 버전·형태 불일치·저장 봉투와 행의 ID/status/mode 불일치는500 INTERNAL_ERROR로 차단하며, 로그에 저장 결과 계약 거부를 남긴다. 데이터를 자동 수정하지 않는다.

기존 QUEUED/RUNNING409,미지원422,FAILED500,없는 작업404 처리는 유지한다. AI 계약 오류로 결과가 거부되면 Worker는 AI_RESPONSE_INVALID 원인을 보존하고 결과를 저장하지 않는다. P08의 실패 응답은 기존 SIMULATION_FAILED이며 원인은 P07에서 조회한다.

## 의미·필드

| 항목 | 계약상 위치/의미 |
|---|---|
| 지표 | target_definition.target=OFFICIAL_ATTENDANCE, unit=PERSONS. 기관 공식 관람객 집계의 합이며 고유인원 보장 없음 |
| Before | baseline.period_total, period_summary.baseline_total, weekly_predictions[].baseline |
| After | period_summary.with_program_total, weekly_predictions[].with_program.estimate |
| 차이/증감률 | comparison.absolute_change/percent_change 및 주별 comparison. 서버 값을 보존 |
| 비교 의미 | 동일 미래 운영일의 신규전시 미포함/포함. comparison_type=MODEL_SCENARIO_DIFFERENCE, is_causal_effect=false |
| Before 근거 | BASELINE_FORECAST_X_EFFECT_RATIO, REFERENCE_ONLY, MODEL_CONDITIONAL, EXCLUDE_NEW_PROGRAM. 검증된 인과적 반사실 아님 |
| 창 | 요청 시작일부터7일, 마지막 창은 요청 종료일로 자름. week.window_index 필수. year/month/week_of_month=null |
| 날짜 | week.start_date/end_date는 창 경계. program_operating_days는 실제 집계 날짜. period aggregated_*는 실제 운영일 최솟값/최댓값 |
| 집계 | 창 Before/After 합과 기간합은 정확히 일치. SUM_OF_WEEKLY_METRICS, REQUEST_OPERATING_DAYS_ONLY. 허용오차를 확대하지 않음 |
| 모델/자료 | model_version,executed_model_version,data_snapshot_id,source_cutoffs,scenario_runs를 보존 |
| 미반영 | input_application,omitted_features_with_reasons,limitations를 그대로 전달. 시간은PARTIALLY_APPLIED+DAILY_GRAIN_ONLY |
| 기타 | audience/dwell/validation_metrics=null, historical_analogs=[]인 현재 핵심 범위 유지 |

## 구간 정책

Before 구간은 개정 계약에 필드가 없다. 추가하지 않는다. 주별 After 구간도 현재 미지원이며 lower/upper=null과 WEEKLY_INTERVAL_UNAVAILABLE을 사용한다.

기간 After lower/upper는 검증된80% 구간을 전달할 자리다. 두 경계의 동시 제공,0≤lower≤estimate≤upper를 확인한다. 미제공이면 둘 다null이고 interval_reason_code가 필수다. 기간 구간을 주차로 나누거나 Before 구간/증감률 구간을 만들어 넣지 않는다.

Phase2 Manifest는 일정별 구간 evidence가 없어 period_interval_validated=true를 차단한다. 이번 테스트는 별도의 합성 Support(true)로 숫자 구간을 전달할 수 있는 계약 동작만 확인했다. 실제 REAL 모델의 구간 검증 완료나80% 정확도를 뜻하지 않는다. 운영용 구간 활성화는 후속 evidence 구현이 필요하다.

## 검증 범위

저장 전 B1 Validator는 신뢰된 접수값·시설휴관·모델/snapshot과 대조한다. Public 계약 검사에서는 지표/단위,창 경계·요청요일 안의 운영일,정확한 합계·차이·비율,구간·미반영 고지를 추가 확인한다. 저장 후 조회에서는 live Manifest를 다시 적용하지 않는다. 따라서 현재 시설 지원 변경이 옛 결과를 바꾸지 않는다.

이번 회귀는 단위/가짜 HTTP/기록형 저장소·트랜잭션/MockMvc 시험이다. 실제 PostgreSQL의 격리/잠금/충돌/복구는 별도의 일회용DB 통합 시험에서 확인해야 한다. 기존 삭제형 JDBC/app 통합 태스크를 개발 DB에 실행하지 않는다.
