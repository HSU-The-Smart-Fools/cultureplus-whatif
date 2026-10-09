# Culture+ What-if Simulator AI

LG U+ Culture+ 2025년 시설 방문데이터와 서울시 문화행사 데이터를 활용하는 시설 방문규모 What-if 예측 영역입니다.

- `data/facility_matcher/`: 시설 매칭
- `data/feature_builder/`: 계절·요일·주말, 공휴일·연휴, 무료·유료 특성 구성
- `model/training/`, `model/inference/`: 모델 학습과 추론
- `analog/`: Historical Analog
- `confidence/`: Confidence / Data Quality
- `api/`: 예측 연동
- `artifacts/`: 모델 산출물
- `mock/`: 연동 테스트 전용 가짜 결과 생성 (실제 모델과 분리)

MVP는 방문규모 예측, Prediction Interval, Historical Analog, Confidence / Data Quality를 제공합니다. 검색트렌드는 범위에서 제외합니다. 세부 구현은 추후 확정합니다.

## Mock AI 실행

Python 3.10 이상에서 저장소 루트 기준 `python -B -m ai.api.mock_server`로 실행합니다.
외부 패키지와 실제 데이터는 필요하지 않습니다. 기본 주소는 `http://127.0.0.1:8001`입니다.
`GET /health`, `POST /internal/predict`를 제공하며 모든 결과는 통합 테스트용 가상 값입니다.
실제 Spring Backend가 이 AI Mock을 호출합니다. Python Backend는 제공하지 않습니다.
공통 계약은 [AI 내부 API v1](../contracts/AI_API.md), Spring 연결·curl·오류 테스트는
[Mock 연동 안내](../docs/MOCK_API.md)를 참고하세요.

가짜 값은 `mock/predictor.py`에만 있으며 실제 추론은 `model/inference/`에 별도로 구현합니다.
공통 API는 predictor를 명시적으로 연결하며, 실패 시 Mock 값으로 자동 대체하지 않습니다.
