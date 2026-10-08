# Culture+ What-if Simulator AI

LG U+ Culture+ 2025년 시설 방문데이터와 서울시 문화행사 데이터를 활용하는 시설 방문규모 What-if 예측 영역입니다.

- `data/facility_matcher/`: 시설 매칭
- `data/feature_builder/`: 계절·요일·주말, 공휴일·연휴, 무료·유료 특성 구성
- `model/training/`, `model/inference/`: 모델 학습과 추론
- `analog/`: Historical Analog
- `confidence/`: Confidence / Data Quality
- `api/`: 예측 연동
- `artifacts/`: 모델 산출물

MVP는 방문규모 예측, Prediction Interval, Historical Analog, Confidence / Data Quality를 제공합니다. 검색트렌드는 범위에서 제외합니다. 세부 구현은 추후 확정합니다.
