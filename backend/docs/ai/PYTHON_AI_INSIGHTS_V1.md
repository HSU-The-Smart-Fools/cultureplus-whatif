# Python AI 분석 정보 공개 확장 계약

2026-11-16 백엔드 구현 기준. Python v3.2 원본과 정식 REAL Manifest 승인 규칙은 변경하지 않는다. 이 문서는 기존 계약 원본을 덮어쓰지 않는 별도 확장 규격이다.

## 1. 버전과 활성화

| 구분 | 기존 | 추가 버전 |
|---|---|---|
| Python compat 공개 응답 |1.4.0-python-sync-compat.1|1.4.0-python-sync-compat.2|
| 미승인 시험 봉투 |1.4.0-python-sync-compat.local-test.1|1.4.0-python-sync-compat.local-test.2|
| 분석 확장 자체 |없음|python-ai-insights.1|

1.3.0/1.4.0/compat.1/local-test.1 생성·검증·저장 결과 조회는 유지한다. 새로운 결과에서만 compat.2 최상위 ai_insights를 추가한다. prediction의 키·원래 숫자·주차·반올림 일관성 flag·prediction_interval=null은 바뀌지 않으며 prediction.transport_contract는 기존 core 규격인 compat.1이다. 내부 Worker checkpoint만 확장 transport .2와 _ai_insights를 사용하고, 공개 시 분리한다.

local-test.2의 실제 경로는 **compatibility_result.ai_insights**다. 미승인 verification 필드는 그대로이며 별도의 REAL 승인이 생기지 않는다. outer2/inner2와 outer1/inner1의 조합만 허용한다. 저장된 버전으로 검증·조회하므로 런타임 flag를 바꾸어도 완료 결과의 버전은 변하지 않는다. DB 컬럼·Flyway 변경은 없다.

일반 B1 실행은 WHATIF_PYTHON_INSIGHTS_ENABLED=false가 기본이다. 명시적 python-sync compat 실행에서만 true로 켤 수 있으며 기존 Manifest/compat 검토 조건은 여전히 필요하다. 로컬 전용 DemoAiClient는 새 확장을 명시 활성화했다. Fixture/A안/정식1.4.0에는 자동 적용하지 않는다.

배포 전 처리 중 작업을 비워야 한다. Worker가 발송 시 저장한 계약과 현재 Client 계약이 다르면 기존 보호 로직이 실패 처리한다. 대기 작업을 버전만 바꾸어 임의 재실행하지 않는다. 이번 갱신 전 활성 작업0건을 확인했다.

## 2. ai_insights 구조

아래 숫자는 설명용 합성 예시다. 실제 측정 예시는 별도 인계 폴더에 있다.

```json
{
  "contract_version": "python-ai-insights.1",
  "source": "PYTHON_V3_2_REPORTED_NOT_BACKEND_VALIDATED",
  "independently_verified": false,
  "schedule_interval_validated": false,
  "requested_start_date": "2026-12-07",
  "requested_end_date": "2026-12-20",
  "blocks": {
    "uncertainty": {
      "baseline_80": [100, 200],
      "with_program_80": [110, 220],
      "nominal_level_reported": 0.8,
      "scope": "REQUEST_PERIOD_TOTAL_OPERATING_DAYS",
      "unit": "PERSONS"
    }
  },
  "availability": { "uncertainty": "PROVIDED_ALLOWLISTED_FIELDS_ONLY" }
}
```

예시는 축약본이다. 실제 availability에는 아래 모든 블록의 사유가 포함된다. blocks의 개별 항목은 선택적이며 생략될 수 있다. 없는 값은0/추정/null 범위로 새로 만들지 않는다. 잘못된 선택 블록은 보류하되 정상 core 예측을 실패시키지 않는다. DB에 보관된 확장이 임의 변조된 경우는 P08 오류로 차단한다.

고정 공통 필드의 검증 상태는 항상 false다. 날짜는 공개 plan.scenario와 일치해야 한다. 임의 자유서술·모델 경로·원시 레코드·calibration 원문은 전달하지 않는다. 알려진 라벨·코드·날짜·숫자 필드만 PythonAiInsights가 추출한다. 이는 구조/전달 검증이며 예측 정확도·인과성 검증이 아니다.

## 3. 허용 필드

| blocks 키 | 공개하는 필드 | 제외 필드/조건 |
|---|---|---|
|explain|status=COMPLETED, baseline/with_program:number, drivers[{driver:알려진5개 라벨,visitors:number,pct_of_baseline:number}]|method/note 및 임의 필드 제외. 합이 총량과 일치하는 인과분해가 아님|
|sensitivity|status, robustness(높음/보통/낮음), max_min_spread_pct, scenarios[{scenario:검토한 날씨/효과 라벨,baseline,with_program,delta_pct,vs_base_pct}]|reading/모델 오차 원문 제외. 대안 계산을 공식 범위로 사용 금지|
|checks|status, items[{level:OK/INFO/WARN,code:알려진 운영/행사 코드}]|행사 제목·관측 임계값 등이 섞인 message 제외. 화면 문구는 코드별로 작성|
|weekday_contribution|rows[{weekday:월~일,days,visitors,share_pct,per_day}], least_loss_weekday, least_loss_per_closure_day, weekend_vs_weekday_per_day|LG 목표층 target_per_day/validation 제외|
|best_windows|status, objective=with_program, n_candidates, current{start_date,value}, top[{start_date,end_date,operating_days,baseline_visitors,with_program_visitors,delta_pct,objective_value,vs_current_pct,reliability?}]|target/delta objective는 이 버전에서 보류. rule/validation 제외|
|duration_options|what=총 관람객, current{end_date,operating_days,visitors,daily_avg}, options[{change_days,end_date,operating_days,visitors,change_pct,proportional_rule_pct,added_days_per_day,added_days_vs_current_avg,reliability?,reading?}]|목표층 범위는 보류. 미검토 조언/goal/확률/validation/change_pct_80 제외|
|uncertainty|baseline_80/with_program_80:숫자2개 배열(0이상,순서), nominal_level_reported=실제 calibration.nominal 0.8, scope/unit|calibration method/level을 검사하되 공개하지 않음. empirical_coverage/n_test/effect_error_reference 등 제외|

best_windows/duration_options는 AI가 이미 반환한 참고 계산만 전달한다. 자동 일정 변경·새 최적화 엔진을 구현한 것이 아니다. 반환된 다른 일정이 현재 시연 허용 창 밖일 수도 있다. P06 허용 여부와 검증 정확도를 보장하지 않으며 클릭만으로 자동 채택해서는 안 된다.

## 4. 보류 및 선택성

availability 사유:

- PROVIDED_ALLOWLISTED_FIELDS_ONLY: 검토한 leaf만 제공. 원본 블록 전체가 아님.
- NOT_RETURNED: AI 응답에 없거나 null.
- WITHHELD_UNSUPPORTED_SHAPE_OR_SCOPE: 형식·단위·scope·라벨을 검토된 형태로 확인할 수 없음.
- WITHHELD_CONFIDENTIAL_OR_MIXED_PROVENANCE: segments, simulation.target_audience, simulation.lgu_insights, decision_card, recommended_plan. LG 구성비·배후지·목표층 인원/조언이 직접 또는 혼합 포함돼 있으므로 권한 확인 전 공개하지 않음.
- WITHHELD_UNSUPPORTED_PUBLIC_GOAL_INPUT: goal_probability. Python은 숫자 goal을 지원하지만 현재 공개 입력 DTO에는 목표 인원 필드가 없음. 임의 목표를 만들어 계산하지 않음.
- DISABLED_NO_EXTERNAL_LLM: interview. 현재 mapper가 항상 false, 외부 LLM 차단 유지.
- WITHHELD_UNREVIEWED_FREE_TEXT: notices 중 미검토 문구. 현재는 날짜만 포함하는 지정 휴관일 안내와 코드에서 확인한 고정 입력 해석 문구만 blocks.notices:string[]로 전달한다. 빈 배열도 정상이다. 이메일/경로/LG 파생 설명 등 임의 문구는 보류한다.

AI 원본 응답은 로컬 비공개 조사 파일에만 보관했고 전체를 DB/P08로 새로 노출하지 않았다. DB checkpoint와 ai_result_jsonb에도 허용목록 결과만 추가된다. 승인 없이 LG 분석을 공개하는 flag는 없다.

## 5. uncertainty 의미

Python simulator/enhance.py uncertainty_v2는 simulation.summary의 기간 전체 baseline_visitors/with_program_visitors에 기간 길이 bucket의 분위수를 곱해 반올림한 배열을 반환한다. 같은 기간의 운영일 전체 공식 관람객 Before/After에 대한 AI 참고값이다. 일별/주차별 구간이 아니다. unit=PERSONS이며 순방문자 인증이 아니다.

actual calibration method가 검토된 v2 문자열, level이 SeMA/NMK 기간 bucket, nominal이0.8인 경우만 전달한다. 다른 fallback·명목 수준·역전 구간은 보류한다. 수치를 다시 계산하지 않으며 자체 coverage 주장/MAE를 검증된 사실로 공개하지 않는다. 공식 prediction.prediction_interval은 계속 null, interval_reason_code=INTERVAL_NOT_VALIDATED_FOR_SCHEDULE다. lower/upper 필드를 채우거나 수치 보간하지 않는다.

## 6. 입력 지원표

현재 checkout Frontend의 core.js/input.js를 읽기 전용으로 확인했다. 팀의 다른 미병합 작업 상태를 추측하지 않는다.

|항목|현재 Frontend 요청|P05/P06|Python /simulate|현재 처리/추가 필요|
|---|---|---|---|---|
|가상인터뷰|전용 공개 요청 키 없음|interview/n_personas는400|interview,n_personas 자체는지원, 외부LLM 필요|B안 false 유지. 4~24명 기능 활성화 안 함|
|목표 인원3000|전용 키 없음|goal_visitors는400|goal 텍스트에서 숫자 파싱, 조건부 goal_probability|입력 계약/정규화/hash/P05/요청mapper를 함께 버전 설계하기 전 미지원. 임의 목표 생성 안 함|
|가족/시니어/2030|현재 화면은 성별·연령 코드 선택|별칭을 age_groups로 보내면400|자유 goal 파서가 일부 언어를 해석하지만 공개 규격과 다름|별칭 자동 매핑 안 함. 명시적인 기존 코드를 선택해야 함|
|성별·연령|F/M/ALL 등과 UNDER_10/10S/20S…70_PLUS|기존 허용 코드 지원|goal에 한국어 연령/성별로 전달, plan.target echo 검사|Python은6개 큰 연령대. UNDER_10/10S→20대미만,60S/70_PLUS→60대이상으로 합쳐짐. 세부 코드별 독립 예측 아님. LG 기반 결과 공개는보류|
|특정 휴관일|operating_schedule.closed_dates|기간 안 날짜 목록 지원|closed 문자열의 한국 날짜로 전달|실제 추가 휴관일 시험 통과. UI가 정규화 결과의 일수 사용|
|무료|fee FREE|지원|무료 문자열|공식 총량에는 미반영 고지 유지|
|성인/아동 정액|PAID+PER_PERSON+adult/child|지원|1인당 성인/아동 문자열|성인5000/아동1000 실제 왕복 통과. 요금 적용을 총량 효과로 해석 금지|
|복합/청소년 요금|Frontend 청소년 금액은 description에 붙임; PARTIAL 생성 가능|PARTIAL/PACKAGE/PER_SESSION 등 B안은422, 모르는 fee 키400|범용 요금 텍스트 자체는 저장 가능|현재 B안은 무료/1인당 정액만. 청소년 설명은 숫자 예측에 미반영. 임의 구조 확장 안 함|
|운영 시각|start_time/end_time|기존 형식 지원·저장|일별 모델에는 시각 입력 없음|기존 DAILY_GRAIN_ONLY/PARTIALLY_APPLIED 고지 유지|

P05/P06 요청 규격은 이번에 확장하지 않았다. 미지원 입력을 조용히 무시하지 않고 실제 HTTP로400/422를 확인했다. 새 P08 확장만 추가하므로 시나리오 hash·P06 멱등성·DB 스키마는 그대로다.

## 7. Frontend 연결 지침

1. compat.2/local-test.2 버전 분기를 추가하고 기존 .1/1.3/1.4 지원을 유지한다.
2. local-test 봉투의 verification을 먼저 표시하고 compatibility_result를 읽는다.
3. prediction은 기존 카드·주차 그래프 경로를 그대로 사용한다.
4. ai_insights.blocks가 존재하는 항목만 추가 표시하고 availability를 미지원 안내에 사용한다.
5. 참고 uncertainty에 AI 보고값/일정 검증 미완료를 표시한다. 공식 범위로 합치지 않는다.
6. LG 관련 보류 블록을 예시나0으로 채우지 않는다. checks는 원문 message 대신 code별 UI 문구를 사용한다.
7. 접속 주소127.0.0.1은 서버 PC 전용이다. 비밀번호는 별도 비공개 경로로 관리하고 로컬 주소가 원격 접속 주소라고 안내하지 않는다.

GitHub 공유용 [합성 계약 예시](examples/python-insights-v1/README.md)를 제공한다. 예시의 숫자·식별자·모델 해시는 합성값이며 실제 AI 응답이나 성능 증거가 아니다. 실제 호출 원문과 로컬 증거는 비공개로 보관하며 저장소에 올리지 않는다. 승인된 REAL compat 직접 호출 성공으로 위장하지 않는다. 현재 정상 서버는 미승인 local-test.2다.


## 8. 일별 시연 입력 확장 (2026-11-17)

기존 Fixture·A안·일반 REAL 입력 및 Manifest 승인 규칙은 그대로다. 명시적으로 optionalDailyInput capability를 제공하는 로컬 시연 Client에서만 P04/P05/P06 description 생략·null·빈 문자열을 정규화된 빈 문자열로 허용한다. 운영 시간은 양쪽 생략/null을 허용하고 정규화된 schedule의 start_time/end_time을 둘 다 null로 저장한다. 한쪽만 제공하면400, 둘 다 제공하면 기존 HH:mm·순서 검증을 한다. 시간을 임의로 채우지 않고 Python 요청에도 보내지 않는다.

compat.2의 normalized scenario 검증만 빈 설명/시간 null 쌍을 허용한다. 예측 수치·공식 구간·기존 .1 결과 검증은 변경하지 않았다. 이는 해당 시연 입력의 추가 허용 범위이며 일반 v1.3의 필수 필드를 전역 제거한 것이 아니다. Frontend는 현행 시간/설명 전송을 유지해도 동작한다. UI에서 제거하려면 core.js의 기본 시간 전송과 description 프로젝트명 대체를 함께 제거해야 한다.

reliability/reading은 검토한 Python 코드 형식만 허용하며 AI 보고 참고문구다. 검증 적중률 표기는 독립 검증된 서비스 성능이 아니므로 상세 팝업에도 이 사실을 표시해야 한다. best_windows의 과거 날짜/시연 창 밖 후보는 신청 가능한 일정으로 해석하지 않는다.
