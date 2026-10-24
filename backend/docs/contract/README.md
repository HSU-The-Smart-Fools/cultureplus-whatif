# CulturePlus API v1.3.1 개발 계약

v1.3.1은 v1.3의 결과 형태를 바꾸지 않고 공통 오류 코드와 저장·worker 규칙을 보강했다. 파일 이름(openapi_v1.3.*)은 그대로 둔다. 변경 목록은 CHANGES.md 맨 위.

1. CONTRACT.md에서 의미 규칙과 구현 순서를 읽는다. v1.3에서 바뀐 부분은 6A(Before/After)와 5장 FALLBACK 항목이다. 변경 목록은 CHANGES.md.
2. openapi_v1.3.yaml을 Swagger Editor나 각 서버의 OpenAPI 도구에서 열어 DTO를 맞춘다. openapi_v1.3.json은 같은 내용이다(검사 스크립트가 일치 여부를 확인한다).
3. 예시: 06은 공통 입력, 11은 Public 결과, 14는 AI Job 입력, 17은 AI 결과다. 25(Before 미제공)와 26(FALLBACK)은 처리 경로 시험용 MOCK 변형, 27은 휴무일(closed_dates) 입력 예시다. 27개 예시와 스키마의 대응은 fixture_manifest.json에 있다. ID·시각은 예시이며 실제 서버는 고유 ID를 발급한다.
4. Python 3.11 이상에서 `python -m pip install -r requirements.txt` 후 `python tests/check_contract.py`로 정적 계약 검사를 실행한다.

이 패키지는 서버 구현 코드가 아니다. 상태 복구·멱등성·비동기 저장은 CONTRACT.md에 따라 팀원이 구현하고 실제 서버 테스트(ACCEPTANCE.md)로 확인해야 한다. 정적 검사 통과만으로 Spring/FastAPI 연동 완료나 모델 성능을 주장하지 않는다.

MOCK의 공통 predictive 조건은 FAC_DEMO_001 / EXHIBITION / 2026-11-16~29 / SAT,SUN / 14:00~20:00이다. 이 조건 밖은 predictable=false와 UNSUPPORTED_MOCK_SCENARIO로 거절한다. STORED 필드만 바꾼 입력에는 같은 고정 수치를 반환할 수 있고, 저장된 scenario에는 실제 입력을 그대로 반영한다. REAL mode는 서버 설정과 검증된 manifest로만 활성화한다.

MOCK 수치(Before 17,200 / After 19,900)는 연동 시험용 고정값이며 모델 예측·검증 결과가 아니다. MOCK forecast_origin은 서버 시험 설정 2026-10-14이며, 관측자료가 없으므로 source_cutoffs의 관측일은 null이다.

검사 결과는 VALIDATION.md에 있다. 실제 E2E·재시작·동시성 시험과 모델 검증은 미실행이다.
