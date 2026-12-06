# What-if U+ — AI 프로토타입 (v3.2 → v5)

서울 문화시설의 **시설·운영 기간·휴관일·목표**를 넣으면

1. 관람객을 **시뮬레이션**하고 (예상 관람객과 80% 범위, 목표 달성 확률, 더 좋은 시기, 기간 조정 효과)
2. **통합 판단표와 추천 기획안**을 만들고 (검증 기준을 넘는 조정만 반영해 다시 계산)
3. **가상인터뷰**로 이유와 개선점을 설명하는 (왜 안 오는지, 무엇을 바꾸면 오는지, 어디에 알릴지)

**기획 의사결정 지원용 AI 모듈**입니다. 숫자는 시뮬레이터와 LG U+ 집계에서만 나오고, 가상인터뷰는 이유 설명에만 쓰입니다.

| 문서 | 대상 |
|---|---|
| **[docs/팀_인계서.html](docs/팀_인계서.html)** (브라우저로 열기) | 백엔드·프론트 팀원: 입력·출력, API, 화면 구성, 표시 규칙 |
| **[docs/ai_결과_API_명세_연동가이드.md](docs/ai_결과_API_명세_연동가이드.md)** | 연동 구현: 제공 방식, API 명세, 응답 필드 전체, 실험 결과 |
| [docs/출력_구조.md](docs/출력_구조.md) · [docs/검증_근거.md](docs/검증_근거.md) · [docs/시연_가이드.md](docs/시연_가이드.md) | 응답 필드 상세 · 실험 수치와 근거 파일 · 시연 순서 |

---

## 목차
1. [기능](#1-기능) · 2. [연동 구조](#2-연동-구조) · 3. [설치와 실행](#3-설치와-실행) · 4. [API](#4-api)
5. [LG U+ 집계 파일](#5-lg-u-집계-파일-git에-없음) · 6. [API 키](#6-api-키) · 7. [실험 내용과 결과](#7-실험-내용과-결과) · 8. [테스트](#8-테스트)
9. [폴더 구조](#9-폴더-구조) · 10. [환경변수](#10-환경변수) · 11. [보안·배포 체크](#11-보안배포-체크) · 12. [변경 이력](#12-변경-이력) · 13. [데이터 출처](#13-데이터-출처)

---

## 1. 기능

### 시설에 따라 결과 단계가 다릅니다 (`status`)
| 단계 | 대상 시설 | `status` | 제공 내용 |
|---|---|---|---|
| **완전 시뮬레이션** | 서울시립미술관 6개 관(서소문본관, 북서울, 남서울, 미술아카이브, 백남준기념관, 사진미술관), 국립중앙박물관 | `COMPLETED` | 아래 기능 전체. 공식 일별 관람객으로 학습·검증된 7곳 |
| 참고 추정 | 서울 소재 박물관·미술관 약 170곳 (예: 서울역사박물관) | `REFERENCE_ESTIMATE` | 연간 실적 기반 참고 관람객·월별, 요일, 성·연령, 더 좋은 시기, 판단표, 추천안, 진단 |
| 공연장 | 서울 문예회관 29곳 (예: 마포아트센터) | `SCALE_BENCHMARK` | 규모·공연 1회당 예매 관객 벤치마크, 진단 |
| 진단만 | 위에 없는 LG U+ 문화시설 약 1,500곳 | `UNSUPPORTED` | LG 기반 방문자 진단(관람객 수는 제공 안 함) |
| 입력 오류 | 모호한 시설명, 날짜 역전, 모든 날 휴관 등 | `INVALID_INPUT` | `result.reason`에 안내 문구 |

### 기능 목록 (완전 시뮬레이션 기준)
| 영역 | 기능 | 응답 필드 |
|---|---|---|
| 입력 해석 | 자연어 기간·휴관(요일, 날짜, 명절, "매월 첫째 화요일")·목표("30대 40대 3만명", "가족") 해석, 해석 결과 안내 | `parsed_input`, `notices` |
| 시뮬레이터 | 프로그램 없을 때/있을 때 예상 관람객, **80% 범위**, 주별 흐름 | `simulation.summary`, `uncertainty`, `weekly` |
| | 목표 인원 달성 확률 | `goal_probability` |
| | 같은 길이의 더 좋은 시기 (1년 안 후보 비교, 신뢰 등급 표시) | `best_windows` |
| | 기간 연장·단축(±2·4주) 효과 | `duration_options` |
| | 요일별 기여, 추가 휴관 시 손실이 가장 작은 요일 | `weekday_contribution` |
| | 날씨·효과 크기 민감도, 결과를 움직인 요인 | `sensitivity`, `explain` |
| LG U+ 진단 | 성·연령 12집단 예상 관람객 비율, 목표층 규모, 방문자 거주지, 홍보 공백 지역, 주중·주말 구성 | `segments`, `simulation.target_audience`, `simulation.lgu_insights` |
| 의사결정지원 | 통합 판단표 7문항(언제·목표 달성·기간 길이·요일·누가·어디에·걸림돌), 문항별 근거와 신뢰도 | `decision_card` |
| | 추천 기획안: 검증 기준을 넘는 조정만 반영해 다시 계산한 수치 | `recommended_plan` |
| | 같은 기간 서울 문화행사, 비슷한 과거 프로그램 검색 | `checks`, 보고서 |
| 가상인터뷰 | LG 구성 패널(예상 관람층·비관람층·목표층) × 서울서베이 실제 응답자 근거 → 방해 요인, 인지 경로, 개선 아이디어 | `interview` |
| 보고서 | 위 내용을 정리한 한국어 마크다운 보고서 | `report.text` |
| 정확도 근거 | 해당 시설 검증 지표 | `scorecard`, `simulation.evidence` |

**제공하지 않는 것:** 프로그램 효과의 크기("+30%"), 기획안 내용으로 흥행 예측, 외국인 관람객, 공연장 기간별 관객. 검증에서 실패했기 때문이며 결과에도 나오지 않거나 경고가 붙습니다(7절).

---

## 2. 연동 구조
AI 모듈은 **별도 서버로 띄우고 백엔드가 HTTP로 호출**하는 구조입니다.
```
[프론트엔드] ──▶ [백엔드] ──HTTP (POST /simulate · /jobs)──▶ [AI 서버: scripts/serve.py, 기본 127.0.0.1:8000]
      ▲             │                                             │ 모델·데이터는 시작할 때 1회 적재
      └─ 화면 표시 ◀─┘ ◀────────────── 응답 JSON ──────────────────┘ 가상인터뷰만 OpenAI API 호출 (키는 AI 서버에만)
```
- 프론트는 AI 서버를 직접 부르지 않고 백엔드만 부릅니다. AI 서버에는 인증이 없으므로 인터넷에 열지 않습니다.
- 백엔드와 같은 서버면 기본값(`127.0.0.1`) 그대로, 다른 서버면 내부망 주소로 띄우고 방화벽으로 백엔드만 허용합니다.
- 백엔드가 파이썬이면 서버 없이 같은 프로세스에서 `whatif.run()`을 불러도 됩니다(4절).

---

## 3. 설치와 실행

### 3-1. 준비물
- **Python 3.11** (3.12 이상 불가: 저장된 모델이 고정 버전 라이브러리로 만들어짐). Windows는 python.org 설치 파일로 설치하면 `py -3.11` 명령이 생깁니다.
- 담당자에게 받은 **LG 집계 압축 파일** `lgu_aggregates_v5.zip` (5절)
- (선택) 가상인터뷰용 **OpenAI API 키** (6절, v5.1 채택 모델 `gpt-6-luna`)

명령은 모두 **`ai_prototype` 폴더 안에서** 실행합니다. 아래는 Windows PowerShell 기준이고, macOS·Linux는 각 단계의 주석을 보세요.

### 3-2. 설치 (처음 한 번, 약 5분)
```powershell
# 1) 가상환경 만들기·켜기 (프롬프트 앞에 (whatif-venv)가 보이면 성공)
py -3.11 -m venv ..\whatif-venv
..\whatif-venv\Scripts\Activate.ps1
#    "스크립트를 실행할 수 없습니다" 오류: Set-ExecutionPolicy -Scope CurrentUser RemoteSigned 후 다시
#    cmd: ..\whatif-venv\Scripts\activate.bat   /   macOS·Linux: python3.11 -m venv ../whatif-venv && source ../whatif-venv/bin/activate

# 2) 라이브러리 설치 (버전 고정)
python -m pip install -r requirements.txt
#    macOS·Linux 서버는 추가로: python -m pip install lightgbm==4.5.0 holidays==0.108

# 3) LG 집계 파일 넣기 (압축 파일 경로는 받은 위치로)
Expand-Archive -Path C:\받은위치\lgu_aggregates_v5.zip -DestinationPath assets\data -Force
#    macOS·Linux: unzip -o ~/받은위치/lgu_aggregates_v5.zip -d assets/data
python -X utf8 scripts/verify_integrity.py        # "ok": true 면 받은 파일이 원본과 같음

# 4) 가상인터뷰 키 (선택): .env 를 만들고 OPENAI_API_KEY= 뒤에 키 입력 (.env.example 에 채택 설정이 들어 있음)
Copy-Item .env.example .env
notepad .env
#    macOS·Linux: cp .env.example .env && nano .env
#    키가 없어도 가상인터뷰만 UNAVAILABLE 이고 나머지 기능은 정상

# 5) 점검
python -X utf8 scripts/check_env.py --warmup      # 마지막 줄 "결과: 준비 완료" 면 끝
```
다음에 다시 쓸 때는 가상환경만 켜면 됩니다(`..\whatif-venv\Scripts\Activate.ps1`).

### 3-3. HTTP 서버 실행 (백엔드 연동)
```powershell
python -X utf8 scripts/serve.py --host 127.0.0.1 --port 8000
#    약 30초 예열 후 "[whatif] serving on http://127.0.0.1:8000" 이 보이면 준비 완료. 끄기: Ctrl + C
#    --no-warmup: 예열 생략(첫 요청이 느려짐) / --port: 다른 포트
```
다른 터미널에서 동작 확인:
```powershell
curl.exe http://127.0.0.1:8000/health
curl.exe -X POST http://127.0.0.1:8000/simulate -H "Content-Type: application/json" --data-binary "@examples/request_example.json"
```
- PowerShell에서는 `curl`이 아니라 **`curl.exe`**로 써야 합니다(`curl`은 다른 명령의 별칭).
- Windows에서 한글이 든 요청은 `-d '...'`로 직접 쓰면 글자가 깨져 400이 납니다. 위처럼 **UTF-8 파일을 `--data-binary "@파일"`**로 보내세요. 백엔드 코드에서 UTF-8로 보내면 문제없습니다.
- 언어별 호출 코드(curl, Java, JavaScript, Python)는 [examples/호출_예시.md](examples/호출_예시.md).

### 3-4. 시연·명령줄 실행
```powershell
python -X utf8 scripts/demo.py              # 시연 시나리오 5개 (인터뷰 포함, 응답 저장) → 보고서는 output\ 폴더
python -X utf8 scripts/demo.py --fast       # 인터뷰 없이 빠르게 (시나리오당 약 15초)
python -X utf8 scripts/demo.py --only 1     # 1번 시나리오만
python -X utf8 scripts/cli.py run "@examples/request_example.json"   # 요청 파일 하나 실행, 결과 JSON 출력
python -X utf8 scripts/cli.py health        # 실행 환경 점검 (JSON)
```
- 처리 시간: 시뮬레이션 약 15~20초, 인터뷰를 포함한 새 입력은 OpenAI 기준 8명 수 초~24명 약 12초가 더 걸림 (같은 입력은 저장된 응답을 바로 씀).
- **시연 전날** `scripts/demo.py`를 한 번 실행해 두면 당일 인터뷰가 바로 나오고 API 지연·비용 걱정이 없습니다([docs/시연_가이드.md](docs/시연_가이드.md)).
- 기간은 **미래 날짜**로 넣으세요. 지난 기간이면 안내가 붙습니다.
- `-X utf8`은 Windows에서 한글 출력이 깨지지 않게 하는 옵션입니다. 항상 붙이세요.
- `pip install -e .`로 설치하면 어디서나 `import whatif`, `whatif serve`, `whatif run ...`을 쓸 수 있습니다.

### 3-5. 자주 나는 문제
| 증상 | 원인과 해결 |
|---|---|
| `No module named scipy` 등 | 가상환경이 꺼져 있거나 다른 python이 잡힘 → 가상환경을 켜고 `python -m pip install -r requirements.txt` |
| `check_env`에 "LG 집계 파일 4개 없음" | `lgu_*.parquet` 4개를 `assets/data/`에 넣지 않음 → 3-2의 3) |
| `verify_integrity`가 `"changed"`에 파일 표시 | 받은 파일이 다르거나 손상됨 → 담당자에게 다시 받기 |
| 라이브러리 버전 `[문제]` 표시 | Python 3.11이 아니거나 버전이 다름 → 새 가상환경에서 다시 설치 |
| 인터뷰가 `UNAVAILABLE` | 키 없음·한도 초과·일시 장애. `reason`에 분류가 나옴. 나머지 결과는 정상 |
| 서버 시작 시 포트 사용 중 오류 | 이미 켜진 서버가 있음 → 끄거나 `--port 8001` |
| 한글이 `???`로 보임 | `-X utf8` 빠짐, 또는 요청을 UTF-8로 보내지 않음 |
| 요청이 400 `BAD_REQUEST` | 필수값(`facility`, `period`) 누락이나 형식 오류 → `error.fields` 확인 |

---

## 4. API
세 가지 호출 방식 모두 같은 요청·응답 형식입니다. 전체 필드는 [API 명세](docs/ai_결과_API_명세_연동가이드.md), 실제 응답은 [examples/](examples/)(상태별 7종), 호출 코드(curl, Java, JavaScript, Python)는 [examples/호출_예시.md](examples/호출_예시.md).

### 4-1. 호출 방식
| 방식 | 사용 | 적합한 경우 |
|---|---|---|
| **HTTP 서버** (권장) | `scripts/serve.py` | Spring·Node 등 어떤 백엔드든 |
| 파이썬 함수 | `sys.path`에 `ai_prototype/src` 추가 → `import whatif; whatif.warmup(); whatif.run(req)` | 백엔드가 파이썬 |
| 명령줄 | `scripts/cli.py run "@요청.json"` (파일), `run '<JSON>'`, 표준입력. stdout은 JSON만, 종료 코드 0 성공 · 1 오류 응답 · 2 사용법 오류 | 배치 작업 (호출마다 적재해서 느림) |

### 4-2. HTTP 엔드포인트
| 메서드·경로 | 설명 | 응답 코드 |
|---|---|---|
| `GET /health` | 버전, 실행 데이터 파일 유무, 모델 로드, 쓰기 권한, 인터뷰 키 설정 여부(값은 안 나옴) | 200 |
| `POST /simulate` | 동기 처리. 인터뷰를 끄면 약 15~20초 | 200 · 400 · 413 · 500 |
| `POST /jobs` | 비동기 접수 → `job_id` (인터뷰 포함 요청용) | 202 · 400 · 413 |
| `GET /jobs/{id}` | `queued`(+`queue_position`) → `running` → `done`(+`response`). 최근 500개 보관 | 200 · 404 |

`INVALID_INPUT`, `UNSUPPORTED`도 200입니다. **권장 흐름:** `interview:false`로 `/simulate`를 불러 결과를 먼저 보여 주고, 같은 요청을 `interview:true`로 `/jobs`에 넣어 2~3초 간격으로 조회해 인터뷰 영역을 채웁니다.

### 4-3. 요청
| 항목 | 필수 | 형식 | 예시 |
|---|---|---|---|
| `facility` | ✔ | 문자열 | `북서울미술관`, `국중박`, `서울역사박물관`, `마포아트센터` |
| `period` | ✔ | 문자열 (1년 이내) | `2027년 7월 1일~2027년 8월 31일`, `2027.7.1~8.31` |
| `closed` | | 문자열 | `월요일, 12월 25일`, `매주 월·화`, `설날`, `매월 첫째 월요일` |
| `goal` | | 문자열 | `30대 40대 3만명`, `2030 여성`, `가족`, `관람객 12만명` |
| `program_name`, `description`, `fee` | | 문자열 | 가상인터뷰와 판단표 점검에 사용 |
| `interview` | | true/false (기본 true) | 가상인터뷰 실행 여부 |
| `n_personas` | | 정수 4~24 (기본 8) | 인터뷰 인원 |
| `include_program_attendance` | | true/false (기본 false) | 완전 시뮬레이션에서 전시 참여 추정값을 개별 필드로 요청 |

`include_program_attendance: true`이면 완전 시뮬레이션의 `result.program_attendance`에 전시 예상 참여 인원(`predicted`, 명), 전시 참여 목표(`goal`, 명), 추정 달성 확률(`probability_pct`, %)을 반환합니다. 목표 인원이 없거나 연령·성별 목표층을 지정하면 전시 전체의 `predicted`만 제공하고 나머지 두 값은 null입니다. 전시 추정에 실패하면 블록 전체가 null입니다. 기존 `simulation.summary`는 시설 방문 기준이며, `goal_probability.what`은 기존 확률의 대상(총 관람객 또는 시설 목표층 인원)을 표시합니다. 목표층 미입력 시 `simulation.target_audience`는 null입니다.

제한: 본문 64KB, 문자열 항목 1,000자. 알 수 없는 항목은 무시하고 `warnings`에 알립니다.

### 4-4. 응답
```json
성공  {"ok": true, "api_version": "1.0", "model_version": "3.2", "status": "COMPLETED",
       "elapsed_sec": 16.2, "warnings": [], "result": { ...결과 전체... }}
실패  {"ok": false, "api_version": "1.0", "error": {"code": "BAD_REQUEST", "message": "'facility'는 필수 문자열입니다.", "fields": [...]}}
내부  {"ok": false, "api_version": "1.0", "error": {"code": "INTERNAL_ERROR", "message": "... 오류 ID: 3f9a…", "error_id": "3f9a…"}}
```
| 상황 | 응답 | 처리 |
|---|---|---|
| 정상 | `ok:true`, `status` 5종 중 하나 | `result`를 화면으로 |
| 사용자 입력 해석 불가 | `ok:true`, `status:"INVALID_INPUT"` | `result.reason` 표시 |
| 요청 형식 오류 | `ok:false`, `BAD_REQUEST` | 백엔드 코드 확인 (`error.fields`) |
| 인터뷰만 실패 (키 없음·한도·장애) | `ok:true`, `result.interview.status:"UNAVAILABLE"`, `reason`에 분류와 오류 ID | 인터뷰 영역에 사유만 표시, 나머지 정상 |
| 내부 오류 | `ok:false`, `INTERNAL_ERROR` | 재시도 가능, `error_id`로 서버 로그(`runtime/logs/`) 추적 |

응답은 항상 엄격한 JSON(UTF-8, NaN 없음)입니다. 오류 원문·서버 경로·키 값은 응답에 나가지 않습니다.

---

## 5. LG U+ 집계 파일 (git에 없음)
LG U+ Culture+ 제공 데이터에서 만든 **시설 단위 집계표 5개**입니다. 원본(개별 기록 CSV)은 들어 있지 않고, 실행에는 이 집계만 필요합니다.

| 파일 (`assets/data/`) | 내용 | 쓰는 곳 |
|---|---|---|
| `lgu_fst_joint.parquet` | 시설 × 월 × 주중/주말 × 성별 × 연령대 인원 집계 | 성·연령 12집단 비율(`segments`), 목표층 규모(`target_audience`) — **없으면 시뮬레이터가 시작되지 않음** |
| `lgu_monthly.parquet` | 시설 × 월 방문 신호 | 시설 진단, 참고 추정 시설의 월별 패턴, 인터뷰 패널 |
| `lgu_catchment.parquet` | 시설별 방문자 거주지(구·시) 분포 | 배후지·홍보 공백 지역, 인터뷰 인물의 거주지 |
| `lgu_dow.parquet` | 시설 × 요일 신호 | 주중·주말 판단, 신호 품질 |
| `lgu_timeslot.parquet` | 시설 × 월 × 주중/주말 낮·저녁 비중 (v4.1~) | 가상인터뷰 방문 시기(`when_pct`) — 없으면 LG 기준 계산을 건너뜀 |

- **기밀이라 git에 올리지 않습니다** (`.gitignore`의 `assets/data/lgu_*`). 담당자가 압축 파일(`lgu_aggregates_v5.zip`, 설치 안내와 지문 포함)을 **팀원 전용 경로**(사내 메신저, 권한을 제한한 팀 드라이브)로 직접 전달합니다. 메일 첨부·공개 링크·외부 AI 서비스 업로드는 금지, 프로젝트가 끝나면 삭제합니다.
- 받은 5개 파일을 `assets/data/`에 넣고 `scripts/verify_integrity.py`를 실행하면 `MANIFEST.json`의 지문(SHA-256)과 비교해 원본과 같은지 확인합니다.
- 파일이 없으면 `check_env.py`와 `verify_integrity.py`가 "LG 집계 파일 없음, 담당자에게 받아 넣으세요"라고 안내합니다.
- 응답에는 **집계 비율과 지역 분포만** 나갑니다. LG 인원 수 자체는 응답에 넣지 않습니다.
- 외부 AI(v5.1 채택: OpenAI API)에는 연령대·성별·거주 구·주중/주말 같은 **범주 정보**와 방문 가능성 %(숫자 1개)만 전달하고, LG 원본·LG 수치는 보내지 않습니다. 1차 가공 정보의 외부 LLM 사용은 2026-11-24 확인받았습니다. OpenAI API 입력은 학습에 쓰이지 않고 오남용 감시용으로 최대 30일 보관됩니다.

---

## 6. API 키
| 키 | 필요 여부 | 설정 |
|---|---|---|
| `OPENAI_API_KEY` | v5.1 가상인터뷰 채택 경로 (없으면 인터뷰만 `UNAVAILABLE`, 호출 안 함) | `.env.example` → `.env`로 복사해 입력(`WHATIF_LLM_PROVIDER=openai`, 모델 `gpt-6-luna`가 들어 있음). `WHATIF_LLM_BUDGET_USD`에서 멈춤 |
| `GEMINI_API_KEY` | 선택 (다른 경로) | **결제가 연결된 Cloud 프로젝트의 키만** 사용. 무료 키는 입력이 학습·사람 검토에 쓰이므로 LG 파생 정보에 쓰지 않음 |

- **키 관리:** OpenAI 결제 설정에서 자동 충전을 끄고 월 한도를 걸어 둡니다. 잔액이 바닥나도 차단이 바로 되지 않을 수 있어 `WHATIF_LLM_BUDGET_USD`(코드 상한)를 함께 씁니다.
- **공유하지 않기:** 키는 담당자가 팀원 전용 경로로 전달하거나 각자 발급해 자기 `.env`에만 넣습니다.
- **서버:** 서버 관리자가 서버 환경변수나 클라우드 비밀값 저장 기능(Secrets)으로 설정합니다. 코드·저장소·문서에 쓰지 않습니다.
- `.env`는 `.gitignore`로 git에서 제외됩니다. 같은 이름의 시스템 환경변수가 있으면 그 값이 우선합니다.
- 키는 요청 헤더로만 전송되고 응답·로그·파일에 남지 않습니다.
- **노출되면** 바로 OpenAI 대시보드(또는 AI Studio)에서 키를 삭제하고 새로 발급합니다(git 기록에 남으면 삭제만으로는 부족).

---

## 7. 실험 내용과 결과
모든 수치는 **학습에 쓰지 않은 기간·시설로 검증**한 값입니다(미래 예측과 같은 조건). 근거 파일과 상세는 [docs/검증_근거.md](docs/검증_근거.md).

### 7-1. 한 줄 요약
| 기능 | 얼마나 믿을 수 있나 |
|---|---|
| 예상 관람객 | 주 단위 오차 약 19% (시설별 13~24%). 80% 범위 안에 실제 값이 76~85% 들어옴 |
| 목표 달성 확률 | "60%"라고 하면 실제로도 약 60% (보정 오차 0.013, 8,855개 기간) |
| 더 좋은 시기 추천 | 차이 20% 이상 후보는 87% 이상 맞음. 추천 기간은 실제로도 상위 4% 수준 |
| 기간 연장·단축 | 증감 오차 10.8%p (단순 비례 계산 19.5%p보다 약 2배 정확) |
| 요일 구성 | 오차 0.4%p |
| 프로그램 효과 | **방향만** 91% 맞음, 크기는 ±20%p 오차 → 크기는 제공하지 않음 |
| 성·연령 구성 | 집단 간 순위 0.72 일치 (서울서베이 실제 응답자 144명 기준) |
| 참고 추정 시설 | 전체 규모 오차 중앙값 26~35% — 참고 수준 |
| 공연장 | 1회당 예매 관객 오차 16%. 기간 관람객 추정은 오차 184%라서 제공하지 않음 |
| 가상인터뷰 | 실제 관람 여부 구분 AUC 0.725, 규칙 위반 답변 0% (542건), 패널 간 결론 충돌 0% |

### 7-2. 시뮬레이터 실험
- **모델:** 시설별 일별 관람객을 달력(요일·공휴일·방학)·날씨·전시 일정 요인으로 학습한 LightGBM(Poisson) + HistGradientBoosting 평균. 미래 기간은 최근 1년 전시 일정이 반복된다고 가정하고, 최근 8주 실적으로 수준을 보정합니다.
- **검증 방식:** 서울시립미술관은 2025년 월 하나씩 빼고 학습 → 뺀 달 예측(12회), 국립중앙박물관은 그 해 이전 자료로만 학습 → 그 해 예측.
- **개선 과정:** 단순 평균(주간 오차 36%) → 달력·날씨(22.8%) → 전시 일정 추가(20.3%) → 앙상블·명절 요인(19.0%). 공휴일 과소추정 0.85 → 0.95.

**시설별 주간 오차** (`tests/accuracy_by_branch.py`)
| 시설 | 하루 평균 | 주간 오차 | 비고 |
|---|---|---|---|
| 미술아카이브 | 585 | 13.1% | |
| 남서울미술관 | 363 | 16.7% | |
| 서소문본관 | 2,401 | 17.3% | 1~4월은 LG 성·연령 표본이 작아 구성비 "참고용" 표시 |
| 사진미술관 | 1,050 | 18.1% | 2025년 5월 개관, 1~4월 실측 없음 |
| 국립중앙박물관 | 9,000~11,600 | 18.4% (연도별 16~20%) | 다음 해 예측까지 검증 |
| 북서울미술관 | 1,840 | 23.5% | 일회성 대형 행사 영향 |
| 백남준기념관 | 51 | 24.0% | 관람객이 적어 비율 오차가 큼 |

**조건 조합 검증** (`tests/validate_grid.py`): 7개 시설 × 계절 4 × 기간 4(1일·2주·2개월·6개월), 휴관 8종·목표 6종을 돌려 가며 배정하고, 시설마다 방향성(휴관 추가 → 감소, 기간 연장 → 증가, 시설 정기휴관 재입력 → 변화 없음, 목표를 키우면 확률 감소, 같은 입력 → 같은 결과)을 확인 → **119/119 통과, 1,884개 점검**.

### 7-3. LG U+ 데이터 실험 — 어디에 쓰고 어디에 안 쓰나
| 사용함 | 근거 | 사용하지 않음 | 이유 |
|---|---|---|---|
| 목표층(성·연령) 순위 | 일치도 0.72 | 관람객 수 추정 | 124곳 상관 0.25 (낮음) |
| 주중·주말 비율 | 실측 1.38배 (인터뷰는 5~18배로 과장) | 프로그램 효과 | 개막 전후 구성 변화 없음 |
| 방문자 거주지 분포 | 상·하반기 안정성 0.99 | 외국인·경쟁 시설 | 상관 0.07 / −0.02 |

### 7-4. 가상인터뷰 실험
| 항목 | 결과 |
|---|---|
| 실제 관람 여부 구분 | 서울서베이 실제 응답 근거를 붙이면 AUC 0.725 (인구통계만 쓰면 0.572) |
| 방문 확률 ↔ 실제 관람 경험 | 순위상관 0.42~0.62 |
| 결론 재현성 | 그대로 쓰면 패널 간 충돌 29% → 재표본 지지 80% 이상인 결론만 단정해 0% |
| 답변 규칙 점검 | 근거·기획안 조건·내부 모순 위반 0% (542건) |
| 쓰지 않는 응답 | 방문 시기(주말 과장 5~18배), 전시 인기 순위(0.10) |

인터뷰 결과는 **관람객 수 예측에 반영하지 않고**, 방해 요인·인지 경로·개선 아이디어 같은 정성 근거로만 씁니다.

### 7-5. 참고 추정·공연장 실험
| 항목 | 결과 |
|---|---|
| 참고 추정 전체 규모 | 오차 중앙값 26~35%, 80% 참고구간은 실제의 ×0.4~1.7 |
| 참고 추정 월별 배분 | 오차 약 20% |
| 참고 추정 기간 비교 | LG 품질 HIGH: 차이 20% 이상 94% 적중 / 그 외 85% |
| 공연장 1회당 예매 관객 | 오차 중앙값 16% |
| 공연장 기간 추정 | 오차 184% → **제공 안 함** |

---

## 8. 테스트
```bash
python -X utf8 tests/test_api.py            # 백엔드 연동: 파이썬·명령줄·HTTP, 요청 검증, 동시 요청, 비동기, 키 없는 서버 (37~38)
python -X utf8 tests/test_security.py       # 보안: 오류 원문·경로·키 미노출, 유료 대체 기본 꺼짐 (10)
python -X utf8 tests/demo_test_v3.py        # 시연 기능 81 케이스
python -X utf8 tests/validate_extensive.py  # 44 케이스 / 926 점검 (키 없으면 898)
python -X utf8 tests/validate_service.py    # 18 케이스 / 224 점검 (키 없으면 218)
python -X utf8 tests/test_conditions.py     # 조건 논리 20
python -X utf8 tests/validate_grid.py       # 7개 시설 × 조건 조합 + 방향성 119 케이스 (약 50분, LLM 호출 없음)
python -X utf8 tests/accuracy_by_branch.py  # 시설별 정확도 (학습에 안 쓴 기간)
python -X utf8 scripts/verify_integrity.py  # 파일 무결성 (MANIFEST.json 지문 비교)
```
v3.2 최종본은 **API 키가 있을 때와 없을 때 모두** 위 테스트를 통과했습니다(키가 없으면 인터뷰만 `UNAVAILABLE`로 확인). 보고서는 `runtime/reports/`에 생깁니다.

---

## 9. 폴더 구조
```
ai_prototype/
├─ src/whatif/             소스코드 패키지 (백엔드가 부르는 곳)
│  ├─ api.py               백엔드용 고정 인터페이스: 요청 검증, 응답 형식, 오류 처리, 동시 요청 보호
│  ├─ server.py            HTTP 서버 (표준 라이브러리만 사용)
│  ├─ __main__.py          명령줄 (scripts/cli.py 또는 설치 후 whatif 명령)
│  ├─ config.py            모든 경로와 설정 (환경변수로 변경 가능)
│  ├─ pipeline/            service.py: 입력 해석과 전체 흐름
│  ├─ simulator/           engine.py 시뮬레이터 · enhance.py 범위·확률·기간 조정 · dss_extras.py 근거·민감도
│  ├─ decision/            integrate.py 판단표·성연령 · recommend.py 추천 기획안 · advisor.py 보고서 · retrieval.py 유사 사례 검색
│  ├─ reference/           tierb.py 참고 추정·공연장 · lgu_insights.py LG U+ 진단
│  └─ interview/           persona_interview.py 가상인터뷰
├─ assets/                 읽기 전용 자원
│  ├─ data/                실행 데이터 (공개 데이터 13개는 git에 포함, LG 집계 lgu_* 4개는 별도 전달)
│  ├─ models/              학습된 시뮬레이터 모델 (models.pkl)
│  ├─ evidence/            실행 중 읽어 보고서·판단표에 표시하는 검증 수치
│  └─ vendor/              lightgbm, holidays (Windows용 번들)
├─ runtime/                실행 중 쓰는 곳: interview_cache/(저장된 인터뷰 응답, git 포함), 로그·보고서·비용 장부(git 제외)
├─ scripts/                serve.py · cli.py · check_env.py · demo.py · verify_integrity.py
├─ tests/                  연동·보안·기능·조건 조합·정확도 테스트
├─ examples/               상태별 응답 예시 7종, 요청 예시, 호출 코드 예시
├─ docs/                   API 명세, 팀 인계서, 출력 구조, 검증 근거, 시연 가이드, 화면 비교
├─ .env.example            API 키 양식 (.env 는 git 제외)
├─ .gitignore / .gitattributes   git 제외 목록 / 파일을 바이트 그대로 보존(무결성 지문 유지)
├─ MANIFEST.json           파일 지문 목록 (verify_integrity.py)
├─ requirements.txt        라이브러리 버전 고정
└─ pyproject.toml          패키지 정의 (pip install -e .)
```

---

## 10. 환경변수
| 변수 | 기본값 | 설명 |
|---|---|---|
| `OPENAI_API_KEY` | (없음) | v5.1 가상인터뷰 채택 경로 (`WHATIF_LLM_PROVIDER=openai`) |
| `GEMINI_API_KEY` | (없음) | 가상인터뷰 다른 경로 (결제 연결 프로젝트 키만) |
| `WHATIF_LLM_PROVIDER` | 자동 (`WHATIF_LLM_URL`이 있으면 `local`, 없고 `GEMINI_API_KEY`가 있으면 `gemini`) | `openai`(v5.1 채택, 직접 지정해야 함) · `gemini` · `local`(WHATIF_LLM_URL, Ollama·vLLM 등) · `mock`(테스트용) |
| `WHATIF_LLM_URL` | (없음) | v5.1: 가상인터뷰용 팀 자체 LLM 서버 주소(OpenAI 호환 `/v1/chat/completions`). 예: RunPod vLLM `https://<pod-id>-8000.proxy.runpod.net/v1/chat/completions` |
| `WHATIF_LLM_MODEL` | `exaone3.5:7.8b` | v5.1: `local` 모델 이름(vLLM `--served-model-name`과 같게). 검증 모델: Qwen3-14B-AWQ |
| `WHATIF_LLM_API_KEY` | (없음) | v5.1: `local` 서버 인증 키(vLLM `--api-key`). `.env`에만 두고 공유 금지 |
| `WHATIF_LLM_NO_THINK` | `0` | v5.1: `1`이면 Qwen3 생각 모드 끔(vLLM `chat_template_kwargs`). 검증 설정은 `1` |
| `WHATIF_LLM_TIMEOUT` | `120` | v5.1: `local` 요청 1건 제한 시간(초) |
| `WHATIF_LLM_CONCURRENCY` | openai·local `16`, 그 밖 `1` | v5.1: 인터뷰 인물 질문 동시 호출 수. 호출 간격 제한이 있는 Gemini·mock 은 항상 차례로 |
| `WHATIF_IV_INTENT_GUIDE` | `auto` | v5.1: 질문에 '방문 가능성에 맞춘 의향 고르기 기준' 추가. `auto` = openai·local(Gemini 질문은 v5 그대로), `1`/`0` 강제 |
| `WHATIF_IV_INTENT_FROM_PROB` | `auto` | v5.1: 의향(intent)을 LLM 답 대신 방문 가능성 구간으로 정함(40% 이상 가겠다, 15% 미만 안 가겠다, 그 사이 잘 모르겠다). `auto` = openai·local(Gemini 는 v5 그대로 LLM 답), `1`/`0` 강제. 실측: 질문 보완만으로는 Qwen3 '가겠다' 0% |
| `WHATIF_IV_BASELINE_ADJUST` | `auto` | v5.1 I2: 데이터 모델 방문 가능성을 '평범한 전시 기준값'으로 주고, LLM이 기획안 내용(주제·요금·요일·기간)에 따라 기준값의 0.3~3배 안에서 조정(`p_go`, 응답에는 노출 안 함). 의향은 조정값 구간으로 정함. 관심도·한마디도 같은 방향으로 답하게 질문 보완. `auto` = openai·local(Gemini·mock 은 데이터 값 그대로), `1`/`0` 강제. 실측: 관심도-의향 어긋남 RunPod 10/48 → 0/72, OpenAI 0/888 |
| `WHATIF_POTENTIAL` | `auto` | v5.1 흥행 잠재력 참고 등급: 기획안 제목(+설명)·시설명으로 지명도·블록버스터 성격을 3회 분류해 '높음'이면 운영 점검에 `BLOCKBUSTER_POTENTIAL` 항목 추가(숫자는 바꾸지 않음). `auto` = openai 공급자이고 키가 있을 때만, `0` 끔. 검증: 과거 75건 중 '높음' 9건의 8건이 예측의 2배 이상(`assets/evidence/potential_v51.json`). '높음'이고 참여 인원을 요청했으면 같은 항목에 흥행 시나리오 `scenario_participants`(참여 예측 × `scenario_multiplier` 2.55)를 붙임(예상 숫자는 그대로) |
| `WHATIF_REPORT_LLM` | `0` | v5.1: `1`일 때만 보고서(`report.text`)를 `WHATIF_LLM_URL` LLM으로 작성. 기본은 템플릿 보고서(v5와 같은 문장) |
| `WHATIF_OPENAI_MODEL` | `gpt-6-luna` | v5.1 가상인터뷰 OpenAI 모델(100만 토큰당 입력 $0.10·출력 $0.50). gpt-6 계열은 temperature 없이 `reasoning_effort=none`, `store=false`로 호출 |
| `WHATIF_GEMINI_MODEL` | `gemini-3.5-flash-lite` | 가상인터뷰 Gemini 모델 |
| `WHATIF_LLM_FALLBACK` | `none` | Gemini 실패 시 대체. `openai:gpt-5.4-mini`로 켜면 `OPENAI_API_KEY`로 유료 호출 |
| `WHATIF_LLM_BUDGET_USD` | `6.80` (`.env.example`은 `1.00`) | OpenAI 호출 누적 상한(달러, `runtime/openai_spend.json`). 다음 호출 전에 확인해 넘기 전에 멈춤 |
| `WHATIF_BARRIER_LLM_ADJUST` | `0` | `1`이면 걸림돌 비율 기준값에 LLM 보정 추가(패널당 1회). v5: 기획안에 가격·운영 요일·시간 요소가 있을 때만 작동. 검증에서 이득 미확인 → 기본 꺼짐 |
| `WHATIF_BARRIER_ADJUST_CAP` | `5` | v4.1: 걸림돌 LLM 보정의 항목별 최대 변화(%p) |
| `WHATIF_WHEN_LLM_ADJUST` | `0` | 방문 시기(LG 구성 기반)에 기획안 특성 LLM 조정(실행당 1회 호출, LG 수치 미전송). v5 기본 꺼짐(검증: 조정 시 LG 대비 오차 0 → 2%p) |
| `WHATIF_CONCEPT_RAKE_RESIDENCE` | `0` | v5: `1`이면 컨셉 테스트 사후 가중에 LG 거주지 마진도 사용(LG 거주지는 주변 방문인구라 가중 손실이 큼 — 기본은 성·연령만) |
| `WHATIF_WHEN_MAX_SHIFT` | `5` | 방문 시기 LLM 조정 최대 폭(주말·저녁 비중, %p). v5에서 10 → 5(35번: LLM 이 주말을 올리는 경향) |
| `WHATIF_CONCEPT_ALLOW_SYNTHETIC` | `0` | v5: `1`이면 SYNTHETIC(가상 샘플) 컨셉 테스트 응답도 읽음 — 시험용, 운영에서 켜지 말 것 |
| `WHATIF_CONCEPT_SEND_FREETEXT` | `0` | v5: `1`이면 컨셉 테스트 자유응답 원문을 donor 근거로 LLM 에 보냄(기본은 범주형 응답만) |
| `WHATIF_IV_FOLLOWUP` | `0` | v5: `1`이면 가상인터뷰 꼬리질문(첫 답을 근거로 자기 점검 → 고친 답을 최종 답으로). 인터뷰 LLM 호출 2배. 응답 필드는 그대로, `caveats[0]`에 `[꼬리질문 적용] n명 중 m명` 표시. 38번 시험: 비관람 이유 분포 현실성↑(오차 9.4→6.7%p), 개인 적중↓ |
| `WHATIF_RUNTIME_DIR` | `./runtime` | 인터뷰 응답 저장소, 비용 장부, 로그 위치 |
| `WHATIF_ENV_FILE` | `./.env` | API 키 파일 위치 |
| `WHATIF_CORS_ORIGIN` | (없음) | 브라우저에서 HTTP 서버를 직접 부를 때만 허용할 출처 |

---

## 11. 보안·배포 체크
| 항목 | 내용 |
|---|---|
| LG 데이터 | `lgu_*.parquet` 4개는 git 제외, 팀원 전용 경로로 별도 전달(5절). `examples/`·API 명세 예시·`assets/evidence/`·인터뷰 저장 응답에는 LG 기반 요약값이 일부 있으므로 **저장소는 비공개로 유지** |
| API 키 | `.env`(git 제외) 또는 시스템 환경변수. 응답·로그·파일에 남지 않음(6절) |
| 유료 호출 | OpenAI는 `WHATIF_LLM_PROVIDER=openai`로 직접 지정할 때만(시스템에 키만 있으면 호출 안 함). 예산 상한에서 멈춤. Gemini 실패 시 OpenAI 자동 대체는 기본 꺼짐 |
| 서버 노출 | 인증 없음. 기본 `127.0.0.1` 유지, 백엔드와 같은 서버나 내부망에서만. 인터넷에 직접 열지 않기 |
| 오류 정보 | 응답에는 오류 분류와 오류 ID만. 상세는 `runtime/logs/errors.log`, `interview_errors.log`에만 |
| 상태 점검 | `/health`는 서버 경로·키 값을 돌려주지 않음 (키는 설정 여부만) |
| 모델 파일 | `assets/models/models.pkl`은 시작할 때 그대로 불러옴. 저장소 쓰기 권한을 팀원으로 제한하고 `verify_integrity.py`로 변조 확인 |
| git | `.gitignore`: `.env`·키 파일, LG 집계, 실행 기록(`runtime/reports`, `logs`, `openai_spend.json`), 캐시·가상환경·편집기 설정 제외. `.gitattributes`: 줄바꿈 변환을 꺼서 클론 후에도 무결성 지문이 같음 |
| 처리 규모 | 요청을 한 번에 하나씩 처리(내부 잠금), 건당 15~20초. 시연·내부용 규모이며 요청이 몰리면 `/jobs` 대기열 사용 |

---

## 12. 변경 이력
| 버전 | 날짜 | 내용 |
|---|---|---|
| v4 | 2026-11-21 | **API·응답 필드 변경 없음**(요청 9개 항목, 응답 키 이름·개수·타입·`model_version` 값 그대로). 바뀐 것은 문장과 인터뷰 값뿐: ① 보고서(`report.text`)에 **'이 전시 프로그램 예상 참여 인원'** 절, 판단표 '목표 인원' 행 `simulator` 문장에 전시 기준 인원·달성 확률 추가(서울시립미술관 중앙 오차 23~29%, 시설 숫자를 전시로 읽을 때 252%) ② **운영 중 갱신**: `runtime/actuals.csv`(facility,date,visitors[,program]) 가 있으면 같은 요청의 보고서·판단표 문장에 갱신값(14일 실측 시 전시 참여 중앙 오차 23%→10%) ③ 가상인터뷰 `visit_probability` 를 LLM 대신 데이터 모델(서울서베이 실제 응답 + LG 거주지 접근성)로 계산, LLM 은 그 숫자에 맞춘 이유만 답함 · 걸림돌 분포(`barrier_pct`)를 '상위 3개 + 확률'로 집계 · LLM 응답 키 고정. 근거: `assets/evidence/program_attendance_v4.json`, `whatif_consulting_experiments/32_v4_build/`, 점검 `tests/test_v4_program.py` |
| v4.1 | 2026-11-21 | **API·응답 필드 변경 없음**(키 이름·개수·타입 그대로, `caveats` 5개 유지 — 문장만 변경). ① 가상인터뷰 `barrier_pct` = 2025 국민문화예술활동조사 표 49(전국값을 패널 성·연령으로 가중; 관람층·비관람층·목표층 구분 없음, 표에 없는 보기는 비어 있음). LLM 보정은 옵션 `WHATIF_BARRIER_LLM_ADJUST=1`(항목별 ±`WHATIF_BARRIER_ADJUST_CAP`=5%p), 기본 꺼짐 ② `when_pct` = LG U+ 같은 시설·같은 달 주중/주말·시간대 구성(코드 계산, 시간대 경계 추정) + '가지 않음' = 100 − 방문 가능성 평균, LLM 은 기획안 특성 조정만(±`WHATIF_WHEN_MAX_SHIFT`=10%p, `WHATIF_WHEN_LLM_ADJUST=0` 으로 끔), LG 수치는 LLM 에 보내지 않음 ③ 의향·정보 경로(페르소나 합산) 비율은 보고서·판단표에서 '참고'로 표시 ④ 주의 문구: 구체적 이유(비용·어색함) 과대, '이유 없음' 과소 경향 ⑤ 방문 가능성 AUC 대표값 0.76(3.4만 명 교차검증). 새 자산: `assets/evidence/barrier_prior_t49.json`, `assets/data/lgu_timeslot.parquet`. 근거: `whatif_consulting_experiments/35_v4_1_build/` |
| v5 (v4.1 기반) | 2026-11-21 | **API·응답 필드 변경 없음**(`caveats` 5개 유지 — 문장만). '새 기획안 반응' 가상인터뷰: ① 컨셉 테스트 실측 층 `src/whatif/concept/`(설문지 `surveys/concept_test_v1.md`, CSV 스키마, 동의 문구, LG 성·연령·거주지 raking, 세그먼트 가중 집계) — `runtime/concept_tests/{plan_id}.csv` 가 있으면 `intent_pct`·`interest_mean`·`barrier_pct`를 실측 값으로, 페르소나는 실측 응답자를 근거(donor)로 답함, 없으면 '실측 응답 없음'·반응 수치 미표시 ② 걸림돌 LLM 보정 옵션은 가격·운영 요일·시간 요소가 있을 때만 작동 ③ `when_pct` 휴관 요일을 LG 요일별 분포로 코드 반영, LLM 조정 상한 기본 5%p ④ 인터뷰 프롬프트가 '특별한 이유 없음·관심 없음'을 정상 답으로 허용 ⑤ 보고서: 기획 점검 체크리스트 → [데이터 수치]/[실측 반응]/[AI 가설], 숫자마다 출처 라벨 ⑥ 변형안 `scripts/concept_whatif.py`, 사전 등록 `scripts/prereg_save.py`·`prereg_evaluate.py`(`predictions/`, 해시). 검색 트렌드 '화제성 신호'는 검증 불채택으로 넣지 않음. 화면: `docs/v5_화면_가이드.md`. 근거: `whatif_consulting_experiments/36_v5_build/` |
| v5.1 (v5 기반) | 2026-11-24 | **API·응답 필드 변경 없음**(요청 9개 항목, 응답 키 이름·개수·타입, `model_version` 값, `caveats` 5개 — openai·local 인터뷰의 방문 가능성 문장만 ⑤에 맞게 변경). ① 국립중앙박물관 시뮬레이터를 **2025년 일별 관람객만으로 다시 학습**(서울시립미술관은 이미 2025년만 사용, 그대로). 학습 코드·특성·하이퍼파라미터·8주 수준 보정 방식은 같고 학습 기간만 바뀜. 검증(학습에 쓰지 않은 2026년 실제 누적 관람객 1~5월·6~8월·9/1~11/18): 구간 로그 오차 0.196 → 0.136, 6~8월 1.21배 → 1.03배, 9~11월 0.96배 → 1.01배. 서울시립미술관 결과는 v5와 바이트 단위로 같음. 위 '정확도' 절의 국립중앙박물관 수치는 v5(2015~2025 학습) 기준 ② 가상인터뷰를 **팀이 빌린 GPU의 로컬 LLM(RunPod vLLM, Qwen3-14B-AWQ)** 으로 실행하도록 `local` 연결 보완(인증 키·생각 모드 끔·제한 시간 환경변수, `WHATIF_LLM_URL`이 있으면 자동으로 `local` 우선) — 인물 범주·방문 가능성 %가 외부 AI 회사로 나가지 않음. 집계는 v5 그대로(질문 보완은 ④·⑤) ③ `WHATIF_LLM_URL`을 넣어도 보고서는 템플릿 그대로(`WHATIF_REPORT_LLM=1`일 때만 LLM 보고서) ④ 로컬 LLM 인터뷰: 인물 질문 동시 호출(기본 16, 실측 8명 81~94초 차례 호출 → 동시 호출), 질문에 방문 가능성에 맞춘 의향 기준 추가, 의향(intent)은 방문 가능성 구간으로 결정(둘 다 local 만 — 실측에서 의향 '잘 모르겠다' 82~100% 쏠림, 질문 보완만으로는 '가겠다' 0%), 관람층·비관람층·목표층 동시 전송(실측 8명 94→24초, 24명 291→50초) ⑤ **I2 기준값+조정**(로컬 LLM 기본, `WHATIF_IV_BASELINE_ADJUST`): 인물별 `visit_probability`를 데이터 모델 값의 0.3~3배 안에서 기획안 내용에 따라 LLM이 조정하고 의향은 그 구간으로, 관심도·한마디도 같은 방향으로 답하게 함. 응답 키는 그대로, openai·local 경로의 `caveats` 중 방문 가능성 문장만 '조정한 값'으로 바뀜(실측 RunPod 8명 × 9건: 관심도-의향 어긋남 10/48 → 0/72, v5.1 에서 같던 무료·유료가 요금·내용에 반응) ⑥ **가상인터뷰 채택 LLM = OpenAI API `gpt-6-luna`**(1차 가공 정보의 외부 LLM 사용 승인 후, RunPod 대체): ④·⑤ 보완을 openai 에서도 기본으로 켬, 동시 호출 16(백엔드 경유 24명: 8개면 20초 초과, 16개면 19초), gpt-6 호출 형식(temperature 없음·`reasoning_effort=none`·`store=false`), 비용 장부 단가 추가·동시 호출 안전, 키 없으면 호출 안 함. 실측(Gemini E11과 같은 37개 전시, 24명): 24명 약 12초, 37건 $0.21~0.25, 관심도-의향 어긋남 0/888, 한마디 중복 없음. 전시 간 순위 예측은 Gemini·OpenAI 모두 불안정(기존대로 숫자 예측에 쓰지 않음) ⑦ **흥행 잠재력 참고 등급**(`WHATIF_POTENTIAL`): 제목·시설명으로 지명도·블록버스터 성격을 OpenAI 3회 분류, '높음'이면 운영 점검 코드 `BLOCKBUSTER_POTENTIAL`(예상 관람객 숫자는 그대로). 과거 75건 검증: '높음' 9건 중 8건이 예측의 2배 이상, '일반' 중앙값 0.99배. 속성으로 숫자를 보정하는 방식(학습·비슷한 전시·검색량·인지도 자동 보정)은 사전 기준을 넘지 못해 넣지 않음 ⑧ **흥행 시나리오 값**: `BLOCKBUSTER_POTENTIAL` 항목에 `scenario_participants`(참여 예측 × 2.55)·`scenario_multiplier` 추가 — 참여 예측 숫자는 그대로, 화면에 '흥행하면 약 ○○명'으로 함께 표시. 2.55 = 과거 '높음' 13건의 실제÷예측 중앙값 2.84(95% 2.55~3.59)의 하한. 과거 전시 217건(서울시립 2011~2017·2020~2021 추가) 중 2025 학습 밖 181건: 중앙 오차 40.6% → 37.3%, '높음' 10건 22%. 거짓 양성(13건 중 2건)이 있어 예상 숫자에 직접 곱하지 않음 ⑨ 성·연령 구성(`segments.all[]`)에 `vs_facility_year_pp`(같은 시설 1년 평균 대비 %p) 추가 — 계산식은 그대로, 기획 기간이 평소와 어떻게 다른지 표시. 전시 속성으로 연령 구성을 바꾸는 방식은 LG 2025 78칸 검증에서 근거 부족(불채택) ⑩ 흥행 보정·화제도(위키)·v6 실험 스위치는 넣지 않음(검증에서 SeMA 이득 없음, 외부 전송 정책 미정). 근거: `assets/evidence/v51_nmk2025_validation.json`, `assets/evidence/v51_interview_local_llm_validation.json` |
| v3.2 | 2026-11-15 | LG 원본 CSV 없이 번들 집계만으로 실행 (전환 전후 대표 입력 16개 결과 동일) · 보안 강화(유료 대체 기본 꺼짐, 오류는 분류·ID만 응답, LG 집계·키 git 제외) · 표시 오류 2건 수정(`excluded_user_closed_days` 중복 계산, `segments.all` 11개 → 항상 12개) · `segments.sample_quality` 추가 · 시설별 정확도·조건 조합·보안 테스트 추가 |
| v3.1 | 2026-11-14 | 시연 테스트 결과 반영(입력 해석·보고서 문구 개선) |

---

## 13. 데이터 출처
| 파일 (`assets/data/`) | 출처 | 이용 조건 |
|---|---|---|
| `lgu_*.parquet` | LG U+ Culture+ (프로젝트 제공 데이터의 집계) | **비공개.** 외부 공유·공개 저장소 금지 |
| `facility_daily.parquet` | 공공데이터포털: 서울시립미술관 분관별 일별 관람객(15078148), 국립중앙박물관 일별 관람객(15144247) | 공공누리, 제공처 안내 |
| `programs.parquet` | 서울시립미술관 전시 일정, 국립박물관문화재단 특별전 관람객(15133003) | 〃 |
| `calendar.parquet` | 날씨: Open-Meteo Historical Weather API / 공휴일: `holidays` 패키지 | Open-Meteo CC BY 4.0 / MIT |
| `chongram_*.parquet` | 문화체육관광부 전국 문화기반시설 총람 2023~2025 | 제공처 안내 |
| `kopis_*` | 공연예술통합전산망(KOPIS) | 출처 표기 |
| `tour_seoul_monthly_2015_2025.csv`, `level_2025_known.csv` | 한국관광 데이터랩 주요관광지점 입장객 통계, 기관 보도자료 | 제공처 안내 |
| `seoul_survey_culture.parquet` | 서울특별시 공공데이터 — 서울서베이 도시정책지표조사 2025, 서울 열린데이터광장(OA-15564), 저작권자 서울특별시 | **공공누리 제1유형(출처표시)** |
| `seoul_culture_events.csv` | 서울 열린데이터광장 서울시 문화행사 정보 | 제공처 안내 |
| `nemotron_personas.parquet` | NVIDIA Nemotron-Personas-Korea (합성 페르소나) | CC BY 4.0 (출처 표기 필요) |

**가상인터뷰가 LLM에 보내는 자료:** 인물마다 ① LG U+ 구성비에 맞춰 뽑은 가상 속성(연령대·성별·거주구·주중/주말) — LG 수치·원자료는 보내지 않음, ② 같은 성·연령·거주구의 서울서베이 응답자 1명의 응답(학력·소득·직업·관람 횟수·여가 등, 응답자 식별자 없음, 공공누리 제1유형), ③ 합성 인물 서사(Nemotron-Personas-Korea, CC BY 4.0), ④ 사용자가 입력한 기획안, ⑤ 국민문화예술활동조사 공개 통계.
본 프로그램은 서울특별시 공공데이터(서울서베이 도시정책지표조사)를 활용했습니다.

번들 라이브러리(`assets/vendor/`): `holidays`(MIT), `lightgbm`(MIT). 각 폴더에 라이선스 파일이 있습니다.

## 채택안 모델 라이선스 (2026-11-27)

**Built with PriorLabs-TabPFN.** 예술의전당·세종문화회관·국립중앙박물관 예측 모델(`whatif/adopted`)은 TabPFN v2 가중치를 바탕으로 만든 모델입니다. 모델 파일은 저장소에 포함하지 않습니다.

| 대상 | 라이선스 | 위치 |
|---|---|---|
| TabPFN v2 가중치(미세조정 파생물 포함) | Prior Labs License v1.1 (Apache 2.0 + 출처 표기 조항 10) | [`LICENSES/TabPFN-v2-weights-LICENSE.txt`](LICENSES/TabPFN-v2-weights-LICENSE.txt) |
| tabpfn 패키지 코드 | Apache 2.0 | 작업자 가상환경의 `tabpfn-10.2.0.dist-info/licenses/` |

- 가중치·모델을 배포하거나 서비스로 제공할 때: 라이선스 사본을 함께 두고, 관련 웹사이트·화면·소개 페이지·문서에 "Built with PriorLabs-TabPFN"을 눈에 띄게 표시합니다(결과 화면 '예측 근거' 카드와 '결과 해석 시 유의사항'에 표시 중).
- 모델을 배포하면 모델 이름이 "TabPFN"으로 시작해야 합니다.
