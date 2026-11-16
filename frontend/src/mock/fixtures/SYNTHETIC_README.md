28~30은 백엔드 codex/ai-contract-phase1 브랜치의 계약 시험 데이터(합성값)를 옮긴 것입니다. 실제 모델 예측이 아니며 LG U+ 자료를 포함하지 않습니다.
- 28: Public 1.4.0 (backend public14/result.json 그대로)
- 29: 1.4.0-python-sync-compat.1 (PythonSyncPublicContractTest 표본과 같은 숫자: 기간 After 340, 주차 합 330 → 반올림 불일치 예시)
- 30: 1.4.0-python-sync-compat.local-test.1 봉투 (29를 compatibility_result에 담음)
- 31: compat.2 전체 블록 합성 예시 (화면 시험용. 숫자는 직접 정한 합성값, LG 자료 없음)
- 32: local-test.2 봉투 + 31
- 33·34: 백엔드 docs/ai/examples/python-insights-v1 원본 (blocks 일부만)
- `35_result_compat2_all_blocks_synthetic.json` — 31번에 백엔드가 지금은 보류하는 블록(목표 확률·관객 구성·지역·추천안·판단표·인터뷰·입력 해석 안내·신뢰 칩)을 모두 합성값으로 채운 화면 준비 확인용. 지역 이름 외 모든 숫자·문구는 지어낸 값이며 LG U+ 자료가 아님 (`?mock=compat2all`).
- `36_result_compat2_stress_synthetic.json` — 긴 이름·긴 문구·큰 숫자(120만 명대)·26주·서울 밖 지역·모르는 코드로 화면 깨짐을 확인하는 극단값 (`?mock=stress`). 모두 지어낸 값.
