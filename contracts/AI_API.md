# Backend ↔ AI API (AI API 1.0, 모델 v3.2 봉투 + 채택안 2026-11-27)

Backend가 AI 서버를 부르는 기준 문서입니다. **2026-11-16 팀 결정으로 Backend·Frontend가 이 API에 맞춥니다.**
이전 문서(v1 `POST /internal/predict`, `ai_predict.*.json`)와 `backend/docs/contract/`의 AI 내부 API(I01~I05·H01)는 이 문서로 대체되었습니다.

## 0. 채택안(2026-11-27) 변경 요약
연동 방식(엔드포인트·봉투·상태 코드·`api_version 1.0`·`model_version 3.2`)은 그대로입니다. 바뀐 것은 아래뿐입니다.

| 구분 | 내용 |
|---|---|
| 지원 시설(채택 경로) | **예술의전당**(홀 9개) · **세종문화회관**(홀 4개) · **국립중앙박물관**(전시실·극장 용). 그 밖의 시설은 기존 v3.2 경로 그대로 |
| 모델 | 3개 시설 전용 예측 모델(“Built with PriorLabs-TabPFN”, 라이선스는 `ai/prototype/LICENSES/`) |
| 요청 추가 필드 | `venue`(홀 이름, 예술의전당·세종은 필수), `genre`(세부 유형 16개), `event_type`(`EXHIBITION`·`PERFORMANCE`·`EXPERIENCE`·`EDUCATION`), `time`(운영 시간 `HH:MM~HH:MM` → 오전/오후), `goal_visitors`(목표 인원 정수) |
| core 의미 | `simulation.summary`는 **선택한 홀 기준**: `baseline_visitors` 0 → `with_program_visitors` = 예상 관람객 중앙값(10명 단위), `delta` 같은 값, `delta_pct` null. `program_attendance.predicted` 같은 값. `simulation.weekly`는 운영일 비례 배분(참고) |
| 응답 추가 블록 | `result.adopted` (version `adopted-2026-11-27`) — 아래 표 |
| 홀 미선택 | 예술의전당·세종문화회관에 `venue`가 없거나 모르는 이름이면 `INVALID_INPUT`, `reason`에 고를 수 있는 홀 목록 |

`result.adopted`
| 키 | 채택 기능 | 주요 필드 |
|---|---|---|
| `facility` | — | `code`(SAC/SEJONG/NMK), `name`, `venue`, `kind`(공연/전시), `n_train`(그 홀 2025 학습 건수) |
| `inputs` | — | `theme`·`theme_source`, `time_slot`·`time_source`, `paid`, `recognition`(0~2)·`recognition_source`, `period_days`, `operating_days` |
| `forecast` | ① 예측+범위+목표 달성 확률 | `visitors`, `range_50`(가능성 높은 범위), `range_80`(넓게 본 범위), `range_80_raw_model`, `range_check`, `daily_avg`, `goal{goal_visitors, probability_pct, bound, reading}` |
| `similar_cases` | ② 과거 유사사례 | `status`, `cases[]{title, venue, start_date, end_date, sessions, total_visitors, sim_level, same[], source}` — 실제 기록(예측 아님) |
| `interview_split` | ③ 가상 인터뷰 긍정·부정 | `positive[]`·`negative[]{who, comment, point}`, `positive_points`, `negative_points` — 비율 없음. 원 응답은 기존 `result.interview` |
| `schedule_design` | ④ 운영 일정 설계 | `rows[]{label, closed_weekdays, operating_days, visitors, change_pct, lg_weekly_share_closed_pct}`, `recommendation{label, basis, why}`, `time_of_day` — LG 기반 |
| `audience_fit` | ⑤ 타깃 적합도·홍보 | `target_fit{target, level, reading}`, `age_levels`, `main_groups`, `main_households`, `promotion[]{signal, suggestion}` — 단계값만, LG 기반 |
| `model` · `notices` | — | 모델 이름·라이선스 표기, 입력 해석 안내 |

예시: [`ai/prototype/examples/response_COMPLETED_adopted_SEJONG.json`](../ai/prototype/examples/response_COMPLETED_adopted_SEJONG.json), `..._adopted_SAC.json`, 요청 `request_adopted_*.json`.
실행: 채택 모델은 AI 서버와 다른 가상환경의 작업자(`scripts/adopted_worker.py`)에서 돕니다. `.env`의 `WHATIF_ADOPTED_PYTHON`에 그 python 경로를 넣습니다(`requirements-adopted.txt`). 첫 요청(또는 예열)에 약 50초, 이후 요청은 몇 초입니다.

| 문서 | 내용 |
|---|---|
| **이 문서** | 엔드포인트, 요청, 응답 봉투, 상태, 오류, 호출 흐름 |
| [ai/prototype/docs/ai_결과_API_명세_연동가이드.md](../ai/prototype/docs/ai_결과_API_명세_연동가이드.md) | `result` 필드 전체, 실험 결과, 제한 사항 |
| [ai/prototype/docs/팀_인계서.html](../ai/prototype/docs/팀_인계서.html) | 화면 구성 제안, 표시 규칙 (브라우저로 열기) |
| [ai/prototype/examples/](../ai/prototype/examples/) | 상태별 실제 응답 7종, 요청 예시, 호출 코드(curl, Java, JavaScript, Python) |
| [ai/prototype/README.md](../ai/prototype/README.md) | AI 서버 설치·실행, LG 집계 파일, API 키 |

## 1. 구조
```
Frontend ──▶ Spring Backend ──HTTP──▶ AI 서버 (python scripts/serve.py, 기본 127.0.0.1:8000)
```
- Frontend는 AI 서버를 직접 부르지 않습니다. AI 서버에는 **인증이 없으므로** Backend와 같은 서버 또는 내부망에만 열고, 외부에 포트를 공개하지 않습니다.
- 모든 요청·응답은 `application/json; charset=utf-8`이고 키는 snake_case입니다.

## 2. 엔드포인트
| 메서드·경로 | 설명 | 응답 코드 |
|---|---|---|
| `GET /health` | 실행 환경 점검: 버전, 데이터 파일, 모델 로드, 쓰기 권한, 가상인터뷰 준비 여부(`ok`, `interview_ready`) | 200 |
| `POST /simulate` | 동기 실행. `interview:false`면 약 15~20초 | 200 · 400 · 413 · 500 |
| `POST /jobs` | 비동기 접수 → `{"ok": true, "job_id": "…", "status": "queued", "poll": "/jobs/…"}` | 202 · 400 · 413 |
| `GET /jobs/{job_id}` | `{"job_id", "status": "queued"\|"running"\|"done", "queue_position", "elapsed_sec", "response"?}`. `done`이면 `response`에 `/simulate`와 같은 응답 전체 | 200 · 404 |

- `INVALID_INPUT`, `UNSUPPORTED`도 **200**입니다(사용자 입력 문제이지 호출 오류가 아님).
- 작업은 AI 서버 메모리에 최근 500개만 보관합니다. AI 서버를 재시작하면 진행 중이던 작업은 사라지므로(404) Backend가 다시 요청합니다.
- 요청은 AI 서버 안에서 한 번에 하나씩 처리됩니다(동시 요청은 순서대로 대기).

**권장 흐름:** ① `interview:false`로 `POST /simulate` → 결과 화면을 먼저 표시 → ② 같은 요청을 `interview:true`로 `POST /jobs` → 2~3초 간격으로 `GET /jobs/{id}` → `done`이면 인터뷰 영역 채우기. (가상인터뷰를 포함한 새 입력은 1~2분, 같은 입력은 저장된 응답으로 즉시)

## 3. 요청
```json
{"facility": "북서울미술관", "period": "2027년 11월 13일~2027년 12월 26일",
 "closed": "월요일, 화요일, 12월 25일", "goal": "30대 40대 3만명", "interview": false}
```
| 필드 | 필수 | 타입 | 설명 |
|---|---|---|---|
| `facility` | ✔ | string | 시설명 (자연어). 예: `북서울미술관`, `국중박`, `서울역사박물관`, `마포아트센터` |
| `period` | ✔ | string | 운영 기간, 1년 이내. 예: `2027년 7월 1일~2027년 8월 31일`, `2027.7.1~8.31` |
| `closed` | | string | 휴관. 예: `월요일, 12월 25일`, `매주 월·화`, `설날`, `매월 첫째 월요일` |
| `goal` | | string | 목표. 예: `30대 40대 3만명`, `2030 여성`, `가족`, `관람객 12만명` |
| `program_name`, `description` | | string | 프로그램명·설명 (가상인터뷰와 판단표 점검에 사용) |
| `fee` | | string | 요금. 예: `무료`, `성인 5000원` |
| `interview` | | boolean | 가상인터뷰 실행 여부. **기본값 true** → 동기 호출에서는 `false`를 명시하세요 |
| `n_personas` | | integer | 인터뷰 인원 4~24 (기본 8) |
| `venue` | 채택 시설 | string | 홀 이름(예술의전당·세종문화회관 필수). 예: `콘서트홀`, `IBK기업은행챔버홀`, `세종대극장`, `극장 용` |
| `event_type` | | string | `EXHIBITION`·`PERFORMANCE`·`EXPERIENCE`·`EDUCATION` (채택 경로의 공연/전시 구분) |
| `time` | | string | 운영 시간 `HH:MM~HH:MM` (채택 경로 오전/오후 판단) |
| `goal_visitors` | | integer | 목표 관람객 수(채택 경로 목표 달성 확률) |
| `genre` | | string | 기획안 세부 유형(채택 경로, 학습 테마로 바로 사용): 클래식·독주·독창회·국악·대중음악·콘서트·연극·뮤지컬·오페라·무용·발레·기타 공연 / 단체전·기획전·개인전(회화)·개인전(공예·디자인)·개인전(서예·서각)·개인전(미디어아트)·개인전(기타)·아트페어·미술제 / 교육·체험. 없으면 Gemini 라벨·제목 규칙 |

- 문자열 필드는 각 1,000자 이하, 본문 64KB 이하입니다.
- 날짜·요일·휴관 해석은 AI가 합니다. Frontend가 날짜 선택기·요일 체크박스를 쓴다면 위 예시 형식의 문자열로 바꿔 보내면 됩니다.
- 정의되지 않은 필드는 무시하고 `warnings`에 알립니다(거절하지 않음).
- 기간은 미래 날짜를 넣습니다. 지난 기간이면 `notices`에 안내가 붙습니다.

## 4. 응답 봉투
```json
성공      {"ok": true, "api_version": "1.0", "model_version": "3.2", "status": "COMPLETED",
           "elapsed_sec": 16.2, "warnings": [], "result": { … }}
요청 오류  {"ok": false, "api_version": "1.0",
           "error": {"code": "BAD_REQUEST", "message": "'facility'는 필수 문자열입니다.", "fields": ["…"]}, "warnings": []}
내부 오류  {"ok": false, "api_version": "1.0",
           "error": {"code": "INTERNAL_ERROR", "message": "요청을 처리하는 중 내부 오류가 발생했습니다. 오류 ID: 3f9a…", "error_id": "3f9a…"}}
```

### `status` (ok=true일 때)
| status | 대상 | `result` 주요 내용 |
|---|---|---|
| `COMPLETED` | 완전 시뮬레이션 7곳 (서울시립미술관 6개 관, 국립중앙박물관) | 예상 관람객·80% 범위·주별, 목표 달성 확률, 더 좋은 시기, 기간 조정, 요일, 성·연령, LG 진단, 판단표, 추천 기획안, 가상인터뷰, 보고서 |
| `REFERENCE_ESTIMATE` | 서울 박물관·미술관 약 170곳 | 참고 관람객(넓은 범위)·월별, 요일, 성·연령, 더 좋은 시기, 판단표, 추천안, 진단, 보고서 |
| `SCALE_BENCHMARK` | 서울 문예회관 29곳 | 공연 1회당 예매 관객 벤치마크, 진단, 보고서 (기간 관람객은 제공 안 함) |
| `UNSUPPORTED` | 그 밖의 LG 문화시설 | LG 기반 진단만, `result.reason` 안내 |
| `INVALID_INPUT` | 모호한 시설명, 날짜 역전, 모든 날 휴관 등 | `result.reason`에 사용자에게 보여 줄 안내 |

### 오류 처리
| 상황 | HTTP | 응답 | Backend 처리 |
|---|---|---|---|
| 요청 형식 오류 (필수값 누락, 타입 오류, 범위 초과, 깨진 JSON) | 400 | `ok:false`, `BAD_REQUEST`, `error.fields` | Backend 코드 확인 |
| 본문 64KB 초과 | 413 | `ok:false`, `PAYLOAD_TOO_LARGE` | 요청 크기 확인 |
| 없는 경로 / 없는 `job_id` | 404 | `ok:false`, `NOT_FOUND` | `job_id`가 없으면 다시 접수 |
| 내부 오류 | 500 | `ok:false`, `INTERNAL_ERROR`, `error_id` | 재시도 가능. AI 서버 로그(`runtime/logs/errors.log`)에서 `error_id`로 추적 |
| 가상인터뷰만 실패 (키 없음·한도·장애) | 200 | `ok:true`, `result.interview.status:"UNAVAILABLE"`, `reason`(분류와 오류 ID) | **오류로 처리하지 않음.** 인터뷰 영역에 사유만 표시, 나머지 결과는 정상 |
| 추천안만 실패 | 200 | `result.recommended_plan.status:"NOT_AVAILABLE"` | 나머지 정상 |
| AI 서버 응답 없음·연결 실패 | — | — | Backend가 timeout(`/simulate`는 60초 이상 권장)과 재시도 처리 |

오류 원문·서버 경로·API 키는 응답에 나가지 않습니다. 응답은 항상 엄격한 JSON(NaN 없음)입니다.

## 5. 화면에 쓰는 주요 `result` 필드 (COMPLETED)
| 화면 요소 | 필드 |
|---|---|
| 입력 해석 안내 (결과 맨 위) | `notices[]`, `parsed_input` |
| 예상 관람객 + 80% 범위 | `simulation.summary.baseline_visitors`·`with_program_visitors`, `simulation.uncertainty.baseline_80`·`with_program_80` |
| 주별 흐름 | `simulation.weekly[]` (`week`, `start`, `end`, `days`, `baseline`, `with_program`) |
| 운영일 | `simulation.program.operating_days`, `excluded_facility_closed_days`, `excluded_user_closed_days` (합 = 기간 일수) |
| 목표 달성 확률 | `goal_probability.probability_pct`, `reading` |
| 더 좋은 시기 | `best_windows.top[]`, 신뢰 등급 |
| 기간 연장·단축 | `duration_options.options[]` |
| 요일 | `weekday_contribution.rows[]` |
| 성·연령 12집단 | `segments.all[]`(항상 12개, 합 100%), `segments.sample_quality`(`LOW`면 백엔드가 이 블록과 목표층 기준 값을 `WITHHELD_LOW_SAMPLE`로 보류하며 `sample_note`는 화면에 내지 않음. 상세: backend/docs/ai/AI_EXTENSIONS_LOCAL_CONTRACT.md) |
| 방문자 거주지·홍보 공백 | `simulation.lgu_insights.catchment`, `promotion_gaps` |
| 판단표 | `decision_card.rows[]` |
| 추천 기획안 | `recommended_plan` |
| 가상인터뷰 | `interview` ("가상 응답" 라벨 필수) |
| 보고서 | `report.text` (마크다운) |

전체 필드와 다른 상태의 필드는 [API 명세 6장](../ai/prototype/docs/ai_결과_API_명세_연동가이드.md)을 보세요.

**표시 규칙:** 예상 관람객은 항상 80% 범위와 함께 · 프로그램 효과 %는 "방향 참고"로만 · 신뢰 등급 칩 그대로 노출 · 참고 추정·공연장은 "참고" 라벨 · AI가 주지 않은 숫자(효과 크기, 외국인, 흥행 순위 등)를 화면에서 만들지 않음.

## 6. AI 서버 실행 (Backend 연동 시험용)
```powershell
cd ai/prototype
python -X utf8 scripts/check_env.py --warmup        # "결과: 준비 완료"
python -X utf8 scripts/serve.py --host 127.0.0.1 --port 8000
```
설치(Python 3.11, LG 집계 파일, API 키)는 [ai/prototype/README.md](../ai/prototype/README.md) 3절에 있습니다. LG U+ 집계 파일은 git에 없으며 AI 담당에게 따로 받습니다.

## 7. 이전 문서
- `contracts/ai_predict.request.example.json`, `ai_predict.response.example.json`: 예전 v1(`/internal/predict`) Mock 예시. **사용하지 않음.**
- `contracts/simulation_request.example.json`, `simulation_response.example.json`: 초기 공개 API 개념 초안. 사용하지 않음.
- `ai/api/`, `ai/mock/`: 예전 v1 Mock 서버. 실제 AI는 `ai/prototype/`입니다.
