# API 명세 초안

시설과 시나리오 조건을 입력받아 방문규모 예측, Prediction Interval, Historical Analog, Confidence / Data Quality를 반환합니다.

- 요청 예시: `../contracts/simulation_request.example.json`
- 응답 예시: `../contracts/simulation_response.example.json`
- 입력 날짜에서 계절·요일·주말, 공휴일·연휴 특성을 구성하고 무료·유료 조건을 반영합니다.

예시의 식별자와 수치는 모두 가상입니다. 필드명, 집계 단위, 예측구간 커버리지, 엔드포인트 및 오류 형식은 확정 전 placeholder입니다. `coverage`는 Prediction Interval의 명목 커버리지이며 Confidence 점수와 구분합니다.
