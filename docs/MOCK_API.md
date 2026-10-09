# AI Mock으로 실제 서비스 흐름 연결하기

구조: **실제 Frontend → 실제 Spring Backend → AI Mock → Spring → Frontend**.
이 저장소에서는 AI Mock만 실행합니다. Python Backend·DB·Public API·Frontend 대체 구현은 없습니다.
Spring/Frontend 소스가 이 체크아웃에는 없으므로 현재 자동 검증 범위는 AI HTTP 계약까지입니다.

## AI 실행

Python 3.10 이상, 외부 패키지·모델·원본 데이터 불필요. 저장소 루트에서:

```bash
python -B -m ai.api.mock_server
```

기본 주소는 `http://127.0.0.1:8001`입니다. 다른 머신/컨테이너에서 접근할 경우:

```bash
python -B -m ai.api.mock_server --host 0.0.0.0 --port 8001
```

이때 Spring에는 `0.0.0.0`이 아닌 AI 호스트의 접근 가능한 IP/주소를 설정합니다.
Spring이 Docker·WSL·별도 PC에서 실행되면 그 환경의 localhost가 AI 호스트와 다를 수 있습니다.
이 서버는 인증 없는 개발 테스트용입니다. Spring에서 접근 가능한 개발 네트워크에서 사용하세요.

## Spring 팀에 전달할 사항

- 내부 계약: [contracts/AI_API.md](../contracts/AI_API.md).
- AI 접속 주소 예시: `http://127.0.0.1:8001`.
- 호출: `POST {AI 접속 주소}/internal/predict`.
- Spring에서 forecast_origin 생성, 기존 DTO를 내부 계약으로 변환, 응답을 기존 Public API에 맞춰 전달합니다.
- `AI_BASE_URL`이라는 이름은 제안일 뿐입니다. 실제 Spring 설정 키와 환경변수 바인딩은 기존 설정을 따릅니다.
- 연결/read timeout 및 HTTP/연결 실패 처리는 Spring이 담당합니다.
- metadata.mode와 limitations를 전달해 화면에서 Mock 결과임을 표시합니다.
- 프론트가 AI를 직접 호출하지 않으므로 AI용 브라우저 CORS 설정은 추가하지 않았습니다.

## AI 단독 확인 (WSL/bash)

```bash
curl http://127.0.0.1:8001/health
curl -i -X POST http://127.0.0.1:8001/internal/predict \
  -H 'Content-Type: application/json' \
  --data-binary @contracts/ai_predict.request.example.json
```

PowerShell에서는 `curl.exe`를 사용하고 여러 줄 명령을 한 줄로 합칩니다.
예시 응답: `contracts/ai_predict.response.example.json`.
기간 예시는 ISO 2027-W39~W42 4주, 주말 운영일 8일입니다.

## 실제 Frontend–Spring–AI 연동 점검

1. AI Mock을 켜고 Spring 실행 환경에서 `/health` 접근을 확인합니다.
2. Spring의 기존 AI 접속 설정을 해당 주소로 맞춥니다.
3. 실제 Frontend에서 Spring의 기존 시뮬레이션 API를 호출합니다.
4. AI 서버 로그의 `POST /internal/predict`와 Spring의 정상 응답 처리를 확인합니다.
5. 화면에 주차·estimate/lower/upper·Analog·조건·Confidence·Data Quality·limitations가 표시되는지 확인합니다.
6. 입력 변경·여러 주·필수값 누락·잘못된 날짜와 아래 오류 상황을 확인합니다.

이 절차는 실제 Spring/Frontend 환경에서 수행해야 하며, AI 단독 테스트 통과가 전체 연동 완료를 의미하지 않습니다.
Public API 요청/응답 형식은 Spring 팀 코드를 기준으로 유지합니다.

## 오류 시나리오

실행 중인 Mock을 Ctrl+C로 종료한 뒤 원하는 모드로 다시 실행합니다.

```bash
# Spring의 read timeout보다 긴 지연을 지정 (최대 60초)
python -B -m ai.api.mock_server --delay-seconds 10

# health는 200, predict는 503
python -B -m ai.api.mock_server --force-error
```

서버를 완전히 끄면 연결 실패를 확인할 수 있습니다.
`{}` POST는 422, 깨진 JSON은 400입니다. Spring이 어떤 공개 오류를 반환하는지는 Spring 구현에 따릅니다.
지연·오류 옵션은 Mock 프로세스 전체에 적용하며 계약 JSON에는 테스트 전용 필드를 추가하지 않습니다.

## 자동 테스트

```bash
python -B -m unittest ai.api.test_mock_api -v
```

AI만 임시 포트에 띄워 정상 계약·예시 일치·재현성·금액 미반영·여러 주·연도 경계·입력 오류·
Mock 지연/오류 옵션·실제 모드의 Mock 응답 거절·예측 실패 시 자동 대체 금지를 확인합니다.
Spring 서버나 가짜 Backend는 생성하지 않습니다.

## 실제 모델 개발 시 유지할 경계

- `ai/mock/predictor.py`: 고정 가짜 숫자·Analog·Confidence. 실제 추론 코드에서 import하지 않습니다.
- `ai/api/schema.py`: Mock/실제 AI 공통 입출력 검증.
- `ai/api/server.py`: predictor를 명시적으로 연결하는 HTTP 경계. 기본 Mock이나 실패 시 fallback 없음.
- `ai/api/mock_server.py`: Mock만 실행하는 진입점과 오류 테스트 옵션.
- `ai/model/inference/`: 향후 실제 모델과 feature 처리 연결 위치. 현재 ML은 구현하지 않았습니다.

실제 AI에는 별도 실행 진입점에서 real predictor와 mode=real을 명시합니다.
Mock의 조건 표시나 고정 숫자를 실제 Feature pipeline으로 재사용하지 않습니다.
AI 계약을 유지하면 Frontend와 Spring에 Mock/Real별 예측 형식을 따로 만들 필요가 없습니다.
현재 Python 표준 HTTP 서버는 개발용이며, 운영 배포 방식은 실제 AI 구현 시 별도로 선택합니다.

Mock에서 applied_features는 조건 표시 예시이며 숫자에 영향을 주지 않습니다.
fee_krw는 미사용, 공휴일은 null/미반영, Confidence·Data Quality는 고정값입니다.
실제 학습·Analog 검색·예측구간 보장·Audience·체류·고도화 기능은 포함하지 않습니다.
