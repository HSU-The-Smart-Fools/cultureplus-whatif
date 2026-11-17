# 공개용 합성 계약 예시

두 JSON은 **직접 정한 합성 숫자와 식별자**로 만든 문서용 응답이다. 실제 모델의 예측값·정확도·AI 실행 증빙이 아니다. LG 집계, 실제 응답 원문, 실제 모델/데이터 해시, 비밀정보를 포함하지 않는다. 예시의 모델·snapshot 해시는0을 반복한 자리표시자다.

- compat-2.synthetic.json: compat.2 공개 응답 구조.
- local-test-2.synthetic.json: 미승인 시험 봉투. compatibility_result에 위 compat.2를 담는다.

공식 prediction.prediction_interval은null이다. ai_insights.blocks.uncertainty의 숫자도 합성 참고값이며 공식 검증 범위가 아니다. 실제 구현에서 값이 없는 블록은 생성하지 않고 availability를 표시한다. source 문자열은 계약상 필드 형식을 보여주기 위한 것으로 이 파일의 AI 실행을 주장하지 않는다.

필드·보류 정책·입력 지원·Frontend 경로는 [확장 계약](../../PYTHON_AI_INSIGHTS_V1.md)을 따른다. 일반 B1 확장은 기본 비활성화이며 Manifest 승인 조건을 바꾸지 않는다. local-test.2는 정식 REAL 승인이 아니다.
