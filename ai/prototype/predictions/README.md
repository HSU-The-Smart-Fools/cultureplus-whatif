# 사전 등록 예측 (predictions/)

개막 전에 예측을 고정 저장하는 곳입니다. 파일 이름은 `{plan_id}_{YYYYMMDD}.json`입니다.
- 한 번 저장한 파일은 덮어쓰지 않습니다. 같은 날 다시 저장하면 `_2`, `_3` 이 붙습니다.
- 파일 안의 `sha256`은 저장 당시 내용의 해시입니다. 개막 후 평가할 때 해시가 맞지 않으면 사후 수정으로 보고 경고합니다.

## 저장되는 예측
각 숫자에는 출처 라벨이 붙습니다.
- 예상 관람객(80% 범위): 데이터 모델(시뮬레이터)
- 세그먼트 구성: LG U+ 구성 × 시뮬레이터
- 주요 걸림돌 상위 3개: 실측(컨셉 테스트), 실측이 없으면 설문 기준(국민조사 표 49)
- 방문 의향: 실측이 있을 때만. 없으면 '미등록'

## 명령
- 저장: `python scripts/prereg_save.py --request request.json`
- 평가: `python scripts/prereg_evaluate.py --pred predictions/{파일}.json --actual-total 실제관람객 [--onsite 현장설문.csv]`
