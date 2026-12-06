# Culture+ What-if Simulator — AI

실제로 쓰는 AI 서버는 **[`prototype/`](prototype/)** 폴더입니다.

| 하는 일 | 내용 |
|---|---|
| 관람객 예측 | 예술의전당·세종문화회관·국립중앙박물관 공간별 예상 관람객, 가능성 높은 범위·넓게 본 범위, 목표 달성 가능성 |
| 운영 일정 | 휴관 요일·운영 시간을 바꿨을 때의 차이와 추천 조합 |
| 관객층·홍보 | 시설을 주로 찾는 층, 목표 관객과 맞는 정도, 홍보 제안 |
| 유사 사례 | 같은 시설에서 열렸던 비슷한 프로그램의 실제 기록 |
| 가상 인터뷰 | 가상 관람객의 관람 의향과 이유 |

| 문서 | 내용 |
|---|---|
| [prototype/README.md](prototype/README.md) | 설치, 실행, 환경변수 |
| [../contracts/AI_API.md](../contracts/AI_API.md) | 백엔드가 AI 서버를 부르는 요청·응답 형식 |

## 저장소에 없는 파일

아래 파일은 `.gitignore`로 제외되어 있으며 담당자에게 개인 USB로 받습니다.

- LG U+ 집계 자료 (`prototype/assets/data/lgu_*.parquet`)
- 예측 모델 파일 (`prototype/assets/data/lgu_*.ckpt`)
- API 키 (`prototype/.env`)

## 예전 폴더

`api/`, `mock/`, `data/`, `model/`, `analog/`, `confidence/`, `artifacts/`는 2026년 10월 초기 연동 시험용(v1 Mock, `POST /internal/predict`)으로 만든 것입니다. 지금 서비스에서는 쓰지 않습니다.
