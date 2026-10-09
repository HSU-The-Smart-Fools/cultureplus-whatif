# Spring Backend ↔ AI 내부 API v1

이 문서는 AI Mock과 향후 실제 AI가 공유할 연동 계약입니다.
Frontend ↔ Spring의 Public API, DB 저장 형식 및 Spring 구현은 변경하거나 정의하지 않습니다.
팀에서 Spring DTO와 이 계약을 맞춘 후, 모델 교체 시에도 동일한 경로·필드·타입을 유지합니다.

## Endpoint

| Method | 경로 | 성공 응답 |
|---|---|---|
| GET | `/health` | 200, `{"status":"ok","mode":"mock"}` (실제 AI는 `real`) |
| POST | `/internal/predict` | 200, 아래 예측 객체를 직접 반환 |

JSON Content-Type: `application/json`. 키는 snake_case입니다.
요청: [ai_predict.request.example.json](ai_predict.request.example.json)
응답: [ai_predict.response.example.json](ai_predict.response.example.json)
예시 응답은 Mock fixture이며 데이터·성능의 근거가 아닙니다.

## 요청

| 필드 | 타입 | 규칙 |
|---|---|---|
| facility_id | string | 필수, 비어 있지 않은 시설 식별자 |
| program_name | string | 필수, 비어 있지 않은 프로그램명 |
| event_type | string | 필수, 비어 있지 않은 행사 유형 |
| description | string | 선택 |
| start_date, end_date | string | 필수, YYYY-MM-DD, 양 끝 포함 |
| operating_schedule | object | 필수, 아래 3개 필드 |
| operating_schedule.days | string[] | MON/TUE/WED/THU/FRI/SAT/SUN, 1개 이상, 중복 불가 |
| operating_schedule.start_time, end_time | string | HH:MM, 같은 날 시작 < 종료 |
| target_audience | string[] | 선택, 입력 대상층이며 Audience 예측 결과가 아님 |
| fee_status | string | 필수, FREE/PAID/PARTLY_PAID/UNKNOWN |
| fee_krw | integer 또는 null | 선택, 0 이상, MVP 예측 Feature로 사용하지 않음 |
| forecast_origin | string | 필수, Spring이 생성하는 시간대 포함 ISO timestamp |

날짜·운영시간은 서울 현지 달력 기준으로 해석합니다. forecast_origin은 UTC 또는 offset을 포함합니다.
시작일 ≤ 종료일, 현재 v1은 최대 366일, 요청 본문은 64 KiB 이하입니다.
정의하지 않은 요청 필드는 422로 거절합니다. 확장 시 팀 간 계약을 먼저 갱신합니다.
예시의 forecast_origin은 테스트용 고정값이며 Spring은 실제 요청 기준시점을 생성해야 합니다.
Mock은 시설 ID 존재 여부나 실제 예측 가능 여부를 검증하지 않습니다.

## 응답

`result`나 `simulation_id` 래퍼 없이 아래 필드를 직접 반환합니다.
Spring이 기존 공개 응답 형식으로 변환·저장하는 방법은 Backend 팀이 유지합니다.

| 필드 | 타입/의미 |
|---|---|
| predictions | object[], 각 원소는 week(string, YYYY-Www), estimate/lower/upper(0 이상 정수) |
| historical_analogs | object[], name(string), same_conditions(string[]), different_conditions(string[]) |
| calendar_context | season(spring/summer/autumn/winter), weekend_open_days(integer), holiday_open_days(integer 또는 null) |
| applied_features | string[] |
| omitted_features_with_reasons | object[], feature(string), reason(string) |
| confidence | low/medium/high, 확률이 아닌 근거 충분성 |
| data_quality | level(low/medium/high), analog_count(0 이상 integer) |
| limitations | string[] |
| metadata | mode(mock/real), contract_version(v1), aggregation(facility_week) |

주차는 ISO 월~일 기준, 날짜순이며 `0 ≤ lower ≤ estimate ≤ upper`입니다.
시설 방문규모를 나타내며 프로그램 참여자·티켓 구매자·순증 방문자·매출이 아닙니다.
analog가 없으면 빈 배열과 count=0으로 표현할 수 있습니다.
공휴일 데이터가 없으면 `holiday_open_days=null`이며 실제 0일과 구분합니다.
현재 season은 시작일 기준입니다. 시작/종료 일부만 포함되는 주도 Mock은 전체 주차를 반환합니다.
실제 모델의 부분 주 집계 의미와 구간 커버리지는 데이터 확인 후 팀 합의가 필요하며,
확정 전에는 Mock 수치나 구간을 검증된 예측으로 해석하지 않습니다.

## 오류

형식: `{"error":{"code":"VALIDATION_ERROR","message":"설명"}}`

| HTTP | code | 의미 |
|---|---|---|
| 400 | INVALID_JSON / INVALID_BODY_SIZE | 깨진 JSON 또는 빈 본문 |
| 404 | NOT_FOUND | 없는 Endpoint |
| 413 | INVALID_BODY_SIZE | 요청 용량 초과 |
| 415 | UNSUPPORTED_MEDIA_TYPE | application/json이 아님 |
| 422 | VALIDATION_ERROR | 필수값 누락·잘못된 값 |
| 500 | AI_INTERNAL_ERROR | 예측 실행·출력 계약 검증 실패 |
| 503 | AI_UNAVAILABLE | 예측 서비스 일시 사용 불가 |

서버 중단·연결 실패·timeout은 HTTP 응답 자체를 받지 못할 수 있습니다.
이를 Frontend에 어떤 공개 오류로 전달할지는 Spring에서 처리합니다.
AI Mock에서 Spring의 오류 매핑이 검증되었다고 간주하지 않습니다.

## Mock → 실제 AI 교체 원칙

- Spring은 `/internal/predict`와 이 계약을 기준으로 연동하고 Mock용 Public API를 만들지 않습니다.
- 가짜 생성 로직은 `ai/mock/`에만 둡니다. 실제 모델은 `ai/model/inference/`에서 별도로 구현합니다.
- `ai/api/schema.py`와 API 경계는 공유합니다. 실제 모델 출력은 AI 내부에서 v1 응답으로 변환합니다.
- `metadata.mode=mock`은 테스트 표시용입니다. 실제 실행은 명시적으로 real로 설정합니다.
- 모델 오류 시 Mock 결과로 자동 대체하지 않습니다. 서버 모드와 응답 모드 불일치도 오류입니다.
- 같은 계약을 유지하면 Spring의 AI 접속 주소 변경만으로 교체할 수 있습니다. 같은 주소로 배포하면 주소 변경도 없습니다.
- 새 기능·필드·집계 의미가 계약을 바꾸는 경우에는 팀 합의가 필요합니다. 모든 미래 변경을 보장하는 계약은 아닙니다.

기존 `simulation_request.example.json`, `simulation_response.example.json`은 초기 공개 API 개념 초안으로
보존했으며, 현재 AI 내부 연동에 사용하지 않습니다. 실행 가능한 내부 계약은 이 문서와 `ai_predict.*` 예시입니다.
