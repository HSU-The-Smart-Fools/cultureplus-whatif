# What-if AI 서버 — API 명세 (v3.2 / API 1.0)

전시·프로그램 기획안을 입력받아 **예상 관람객 시뮬레이션과 의사결정지원 결과**를 JSON으로 돌려주는 서버입니다.
결과는 확정 예측이 아니라 근거·신뢰도가 함께 붙은 참고 판단입니다.

---

## 1. 제공 방식

| 항목 | 내용 |
|---|---|
| 방식 | HTTP + JSON (UTF-8), 인증 없음 (내부망용) |
| 기본 주소 | `http://127.0.0.1:8000` |
| 실행 | `python -X utf8 scripts/serve.py --host 127.0.0.1 --port 8000` (설치·점검은 `README.md`) |
| 처리 시간 | 1건 약 15~20초 (가상인터뷰 포함 시 더 걸림) |
| 동시성 | 한 번에 1건씩 순서대로 처리, 동시 요청은 대기 후 처리 |
| 버전 | `api_version: "1.0"`, `model_version: "3.2"` |
| 실제 응답 예시 | `examples/response_*.json` (상태별 7종), 요청 예시 `examples/requests.json` |

---

## 2. 제공 기능

| 기능 | 설명 | 응답 필드 |
|---|---|---|
| 입력 해석 | 자유 형식 시설명·기간·휴관·목표를 해석 | `parsed_input`, `plan`, `notices` |
| 예상 관람객 | 프로그램 없을 때 / 있을 때 관람객 수, 80% 범위 | `simulation.summary`, `simulation.uncertainty` |
| 주차별 추이 | 주 단위 예상 관람객 | `simulation.weekly` |
| 요일별 기여 | 요일별 관람객 수·비중 | `weekday_contribution` |
| 목표 달성 확률 | 목표 인원 달성 확률과 판정 | `goal_probability` |
| 성별·연령 구성 | 성별×연령 12개 집단 예상 관람객 비율, 목표층 인원 | `segments`, `simulation.target_audience` |
| 더 좋은 시기 | 다른 시작일 후보와 현재안 대비 차이 | `best_windows` |
| 기간 연장·단축 | 운영 기간을 바꿨을 때 관람객·목표 확률 | `duration_options` |
| 영향 요인 | 주말·날씨·공휴일·방학·신규전시 효과 분해 | `explain` |
| 날씨 민감도 | 기온·강수 시나리오별 변화 | `sensitivity` |
| 점검 사항 | 운영일 수, 기존 전시와 겹침 등 경고 | `checks` |
| 통합 판단표 | 질문별 답·근거·신뢰도 요약 | `decision_card` |
| AI 추천 기획안 | 현재안 대비 변경 권장 항목과 이유, 실행 제안 | `recommended_plan` |
| 가상인터뷰 (선택) | 페르소나 응답 기반 방문 의향·방해 요인·인지 경로 | `interview` |
| 시설 진단 | 방문자 거주지, 홍보 공백 지역, 주중·주말 연령 구성 | `simulation.lgu_insights` / `diagnosis` |
| 정확도 근거 | 해당 시설 검증 지표 | `scorecard`, `simulation.evidence` |
| 전체 보고서 | 위 내용을 정리한 마크다운 보고서 | `report.text` |

### 지원 시설과 결과 종류
| 구분 | 시설 | `status` | 제공 기능 |
|---|---|---|---|
| 완전 시뮬레이션 | 서소문본관, 북서울미술관, 남서울미술관, 미술아카이브, 백남준기념관, 사진미술관, 국립중앙박물관 | `COMPLETED` | 위 기능 전체 |
| 참고 추정 | 서울 소재 박물관·미술관 (예: 서울역사박물관) | `REFERENCE_ESTIMATE` | 참고 관람객·월별, 요일별, 성별·연령, 더 좋은 시기, 판단표, 추천안, 시설 진단, 보고서 |
| 공연장 | 서울 문예회관 29곳 (예: 마포아트센터) | `SCALE_BENCHMARK` | 규모·예매 실적 벤치마크, 시설 진단, 보고서 |
| 미지원 | 등록되지 않은 시설 | `UNSUPPORTED` | 안내 문구 |
| 입력 오류 | 해석 불가 입력 (예: "미술관", 종료일<시작일) | `INVALID_INPUT` | 안내 문구 (`result.reason`) |

상태별로 제공하지 않는 필드는 응답에 없거나 `null`입니다.

---

## 3. 엔드포인트

| 메서드 | 경로 | 설명 | 응답 코드 |
|---|---|---|---|
| `GET` | `/health` | 서버·환경 상태 | 200 |
| `POST` | `/simulate` | 동기 실행, 결과 즉시 반환 | 200 / 400 / 413 / 500 |
| `POST` | `/jobs` | 비동기 접수 (오래 걸리는 요청용) | 202 / 400 |
| `GET` | `/jobs/{job_id}` | 비동기 작업 상태·결과 | 200 / 404 |

| HTTP 코드 | 의미 |
|---|---|
| 200 | 처리 완료 (`INVALID_INPUT`, `UNSUPPORTED`도 200) |
| 202 | 작업 접수 |
| 400 | `BAD_REQUEST` — 필수값 누락, 타입 오류, 깨진 JSON |
| 404 | `NOT_FOUND` — 없는 경로 / 없는 작업 |
| 413 | `PAYLOAD_TOO_LARGE` — 본문 64KB 초과 |
| 500 | `INTERNAL_ERROR` — 서버 내부 오류 (`error_id` 포함) |

---

## 4. 요청

`POST /simulate`, `POST /jobs` 공통 · `Content-Type: application/json; charset=utf-8`

| 필드 | 타입 | 필수 | 설명 | 예시 |
|---|---|---|---|---|
| `facility` | string | ✅ | 시설명 | `"북서울미술관"` |
| `period` | string | ✅ | 운영 기간 (자유 형식) | `"2026년 11월 14일~2026년 12월 27일"`, `"2026-07-01~2026-08-31"` |
| `closed` | string | | 휴관 | `"월요일, 12월 25일"`, `"월요일, 설날"` |
| `goal` | string | | 목표 | `"가족 관람객 3천명"`, `"20대 방문객 증가"`, `"관람객 최대"` |
| `program_name` | string | | 프로그램명 | `"미디어아트 체험전"` |
| `description` | string | | 프로그램 설명 | `"사운드 설치 중심의 체험형 전시"` |
| `fee` | string | | 요금 | `"무료"`, `"유료"` |
| `interview` | boolean | | 가상인터뷰 실행 (기본 `false`) | `true` |
| `n_personas` | integer | | 인터뷰 인원 4~24 (기본 8) | `8` |

문자열은 각 1,000자 이하. 정의되지 않은 필드는 무시되고 `warnings`에 기록됩니다.

```json
{ "facility": "북서울미술관",
  "period": "2026년 11월 14일~2026년 12월 27일",
  "closed": "월요일, 12월 25일",
  "goal": "가족 관람객 3천명" }
```

---

## 5. 응답

### 5-1. 공통 틀
```jsonc
// 성공 (200)
{ "ok": true, "api_version": "1.0", "model_version": "3.2",
  "status": "COMPLETED", "elapsed_sec": 15.7, "warnings": [],
  "result": { ... } }

// 실패 (400 / 404 / 413 / 500)
{ "ok": false, "api_version": "1.0",
  "error": { "code": "BAD_REQUEST",
             "message": "'facility'는 필수 문자열입니다.",
             "fields": ["'facility'는 필수 문자열입니다."],
             "error_id": "(500일 때만)" },
  "warnings": [] }
```
값이 없으면 `null` (NaN·Infinity 없음).

### 5-2. 비동기 작업
```jsonc
// POST /jobs → 202
{ "ok": true, "job_id": "d1ce65cb…", "status": "queued", "poll": "/jobs/d1ce65cb…" }

// GET /jobs/{job_id} → 200
{ "job_id": "d1ce65cb…", "status": "queued | running | done",
  "queue_position": 1, "elapsed_sec": 16.2,
  "response": { /* status가 done일 때: 5-1 공통 틀 전체 */ } }
```
완료된 작업은 최근 500건까지 보관됩니다.

### 5-3. `GET /health`
```jsonc
{ "ok": true, "interview_ready": false, "api_version": "1.0", "model_version": "3.2",
  "checks": { "python": {...}, "libraries": {...}, "data_files": {...}, "assets": {...}, ... } }
```
`ok`: 시뮬레이션 가능 여부 · `interview_ready`: 가상인터뷰 API 키 설정 여부

---

## 6. `result` 필드 명세

### 6-1. 공통
| 필드 | 타입 | 내용 |
|---|---|---|
| `status` | string | 결과 종류 (2절 표) |
| `reason` | string? | `INVALID_INPUT` / `UNSUPPORTED` 안내 문구 |
| `parsed_input` | object | 입력 해석 결과. `facility.status`: `OK` · `AMBIGUOUS` · `NOT_SUPPORTED` |
| `plan` | object | 계산에 쓴 기획안: `start_date`, `end_date`, `days_of_week[]`, `closed_dates[]` |
| `notices` | string[] | 입력 해석 안내 (휴관 처리 내역, 인터뷰 불가 사유 등) |
| `report` | object | `text`: 마크다운 전체 보고서 |

### 6-2. 예상 관람객
| 필드 | 내용 |
|---|---|
| `simulation.summary` | `baseline_visitors`(없을 때), `with_program_visitors`(있을 때), `delta`, `delta_pct` |
| `simulation.program` | `operating_days`(운영일), `excluded_facility_closed_days`(시설 정기휴관), `excluded_user_closed_days`(입력한 휴관으로 빠진 날). 세 값의 합 = 기간 전체 일수 |
| `simulation.uncertainty` | `baseline_80: [하한, 상한]`, `with_program_80: [하한, 상한]` — 80% 범위 |
| `simulation.weekly[]` | `week`, `start`, `end`, `days`, `baseline`, `with_program`, `delta_pct` |
| `weekday_contribution.rows[]` | `weekday`, `days`, `visitors`, `share_pct`, `per_day`, `target_per_day` |
| `goal_probability` | `goal`(목표), `predicted`(예측), `probability_pct`, `reading`(판정 문구), `what`(목표 대상) |

```json
"summary": { "baseline_visitors": 47260, "with_program_visitors": 54730, "delta": 7470, "delta_pct": 15.8 },
"uncertainty": { "baseline_80": [40710, 59340], "with_program_80": [47140, 68720] },
"goal_probability": { "goal": 30000, "predicted": 22860, "probability_pct": 3, "reading": "달성 어려움" }
```

### 6-3. 성별·연령 구성
| 필드 | 내용 |
|---|---|
| `segments.all[]` | 항상 12개 집단 (6개 연령 × 남녀), 합계 100%. 데이터가 없는 집단은 0%. `segment`, `expected_visitor_share_pct`(예상 관람객 비율), `lg_presence_share_pct`(보정 전 체류 비율), `vs_facility_year_pp`(v5.1, 같은 시설 1년 평균 구성 대비 차이 %p, 선택) |
| `segments.sample_quality` | `OK` / `LOW`. `LOW`면 그 시설·기간의 LG 표본이 작아 구성비가 소수 인원에 좌우될 수 있음 (현재 서소문본관 1~4월) |
| `segments.sample_note` | `LOW`일 때 안내 문구, 아니면 `null` |
| `segments.top[]` | 비율 상위 4개 집단 |
| `segments.method`, `validation` | 산출 방법, 검증 결과 |
| `simulation.target_audience` | 목표층 `label`, `visitor_weighted.share_pct`(비중), `baseline` / `with_program`(인원) |
| `simulation.lgu_insights.audience.age_mix_pct_by_weekpart` | 주중·주말별 연령 구성 % |

- 연령 구분: `20대 미만`, `20대`, `30대`, `40대`, `50대`, `60대 이상` / 성별: `여성`, `남성` → `segment` 값 예: `"40대 여성"`
- 비율만 제공합니다. 성별 합계·연령 합계는 12개 값을 더하고, 집단별 인원은 `비율 × with_program_visitors`로 환산합니다.
- 참고용 구성비이며, 20~30대가 실제 관람객 조사보다 낮게 나오는 경향이 있습니다.

```json
"segments": { "top": [
  { "segment": "40대 여성", "expected_visitor_share_pct": 12.4, "lg_presence_share_pct": 8.1 },
  { "segment": "30대 여성", "expected_visitor_share_pct": 11.3, "lg_presence_share_pct": 5.8 } ] }
```

### 6-4. 기획 대안
| 필드 | 내용 |
|---|---|
| `best_windows` | `objective_label`, `current{start_date, value}`, `top[]`: `start_date`, `end_date`, `objective_value`, `vs_current_pct`, `reliability` |
| `duration_options` | `current{end_date, operating_days, visitors, goal_probability_pct}`, `options[]`: `change_days`, `end_date`, `visitors`, `change_pct`, `goal_probability_pct`, `reliability`, `reading` |
| `explain.drivers[]` | `driver`(요인명), `visitors`(기여 인원, ±), `pct_of_baseline` |
| `sensitivity.scenarios[]` | `scenario`, `baseline`, `with_program`, `vs_base_pct` |
| `checks.items[]` | `level`(`OK` · `INFO` · `WARN`), `code`, `message`. v5.1: `code`=`BLOCKBUSTER_POTENTIAL`(흥행 잠재력 높음, 참고)이고 참여 인원을 요청했으면 `scenario_participants`(흥행 시나리오 참여 인원 = 참여 예측 × 배수, 10명 단위 정수)·`scenario_multiplier`(2.55) 추가(선택). 참여 예측 숫자는 바뀌지 않음 |

### 6-5. 의사결정지원
| 필드 | 내용 |
|---|---|
| `decision_card.rows[]` | `question`, `answer`, `simulator`(시뮬레이터 근거), `lg`(LG 데이터 근거), `interview`(인터뷰 근거), `reliability`, `source_label` |
| `recommended_plan.verdict` | 종합 판정 (예: `"2개 항목 조정 권장"`) |
| `recommended_plan.recommended_plan` | 추천 기획안: `start_date`, `end_date`, `days_of_week`, `closed_dates`, `operating_days` |
| `recommended_plan.changes[]` | `item`, `current`, `recommended`, `why`, `source` |
| `recommended_plan.optional[]` | 선택 조정 제안 |
| `recommended_plan.actions[]` | `area`, `action`, `source`, `reliability` — 대상·홍보 지역 등 실행 제안 |

```json
"changes": [{ "item": "운영 기간", "current": "2027-11-13~2027-12-26",
              "recommended": "2027-09-10~2027-10-23",
              "why": "목표층 참고값 기준 +33% (순위 신뢰 가능)", "source": "시뮬레이터 기간 비교" }]
```

### 6-6. 시설 진단
| 필드 | 내용 |
|---|---|
| `lgu_insights.catchment.top_districts[]` | 방문자 거주 구 `district`, `share_pct` |
| `lgu_insights.promotion_gaps.under_reached[]` | 홍보 공백 구 `district`, `this_pct`, `same_type_avg_pct` |
| `lgu_insights.peers[]` | 비슷한 시설 `name`, `type` |
| `lgu_insights.signal_quality.level` | 데이터 신호 품질 `HIGH` / `LOW` |

참고 추정·공연장은 같은 구조가 `result.diagnosis`에 들어 있습니다.

### 6-7. 참고 추정·공연장
| 필드 | 내용 |
|---|---|
| `reference_estimate` (`REFERENCE_ESTIMATE`) | `period_visitors_reference`, `band80[하한, 상한]`, `daily_avg_reference`, `operating_days`, `monthly[]{month, days, visitors}`, `history{연도: 관람객}`, `source` |
| `reference_estimate` (`SCALE_BENCHMARK`) | `users_per_performance_day`, `seats_total`, `rank_among_seoul_arts_centers`, `kopis.recent_12m{tickets, shows, performances}`, `not_provided`(제공하지 않는 항목과 사유) |

### 6-8. 가상인터뷰 (`interview: true`일 때)
| 필드 | 내용 |
|---|---|
| `status` | `COMPLETED` / `UNAVAILABLE` (API 키 없음·LLM 장애. `reason`(오류 분류)과 `error_id`만 있고 나머지 결과는 정상) |
| `n_personas` | 인터뷰 인원 |
| `summary.visit_probability_mean`, `visit_probability_ci80` | 평균 방문 의향 확률, 80% 범위 |
| `summary.barrier_pct`, `channel_pct`, `when_pct`, `intent_pct` | 방해 요인·인지 경로·선호 시기·의향 분포 (항목별 %) |
| `summary.barrier_top`, `channel_top` | 최다 응답 `value`, `support_pct`, `stable` |
| `summary.quotes` | 대표 발언 |
| `answers[]` | 페르소나별 `age`, `sex`, `district`, `visit_probability`, `interest`, `intent`, `barrier`, `channel`, `comment` |
| `caveats[]` | 해석 주의 문구 (항상 5개, v5부터 문장 앞에 고정 출처 표지 — `docs/v5_화면_가이드.md` 0절) |

**v5 값의 출처(필드 이름·개수는 같음):**
- `barrier_pct`·`barrier_top`: 실측(컨셉 테스트)이 있으면 실측, 없으면 국민조사 표 49(전국값, 패널 성·연령 가중).
- `when_pct`: LG U+ 구성(휴관 요일 반영). '가지 않음' = 100 − `visit_probability_mean`.
- `intent_pct`·`interest_mean`: 실측이 있으면 실측, 없으면 가상 응답 합산(참고, 표시 안 함 권장).
- `channel_pct`·`answers[]`·`quotes`: 가상 응답.
- `*_top.value`는 항상 같은 분포의 1위입니다.

### 6-9. 신뢰도 관련 필드
결과의 확실성 정도를 나타내는 필드입니다. 값은 사람이 읽는 한국어 문구입니다.

| 필드 | 값 예시 |
|---|---|
| `reliability` | `"순위 신뢰 가능"`, `"우세 가능성"`, `"차이 불확실"` |
| `reading` | `"달성 어려움"`, `"운영일 수에 거의 비례"` |
| `caveats`, `notices`, `validation`, `rule` | 해석 주의·검증 근거 문구 |

---

## 7. 실험·검증 결과 요약

모든 수치는 **학습에 쓰지 않은 기간·시설로 검증한 값**입니다 (미래를 예측하는 것과 같은 조건).
상세 수치와 근거 파일: `docs/검증_근거.md`

### 7-1. 한 줄 결론
| 기능 | 얼마나 믿을 수 있나 |
|---|---|
| 예상 관람객 | 주 단위로 실제와 평균 **약 19% 차이**. 80% 범위 안에 실제 값이 **76~85%** 들어옴 |
| 목표 달성 확률 | "60%"라고 하면 실제로도 **약 60%** 달성 (보정 오차 0.013) |
| 더 좋은 시기 추천 | 차이가 20% 이상 나는 후보는 **87% 이상** 맞음. 추천 기간은 실제로도 **상위 4%** 수준 |
| 기간 연장·단축 | 증감 오차 **10.8%p** (단순 비례 계산 19.5%p보다 약 2배 정확) |
| 프로그램 효과 | 효과 **방향 91%** 맞음, 크기는 ±20%p 오차 |
| 성별·연령 구성 | 집단 간 순위 **0.72** 일치 (실제 응답자 144명 기준) |
| 참고 추정 (일별 데이터 없는 시설) | 전체 규모 오차 중앙값 **26~35%** — 참고 수준 |
| 공연장 | 1회당 예매 관객 오차 **16%**. 기간 관람객 추정은 오차가 커서(184%) **제공하지 않음** |
| 가상인터뷰 | 실제 관람 여부 구분력 **AUC 0.725**. 규칙 위반 답변 **0%** (542건) |

### 7-2. 시뮬레이터 (완전 시뮬레이션 7곳)
| 항목 | 결과 | 쉽게 말하면 |
|---|---|---|
| 주간 관람객 오차 (WAPE) | 서울시립미술관 19.0%, 국립중앙박물관 18.9% | 주 단위 예측이 실제와 평균 약 19% 차이 |
| 80% 범위 적중률 | 76~85% (기간 7~182일) | 범위가 실제를 놓치는 경우는 5번 중 1번 정도 |
| 목표 달성 확률 보정 | 오차(ECE) 0.013, 8,855개 기간 | 확률 숫자를 그대로 믿어도 됨 |
| 기간 비교 (4주 이상) | 차이 20%↑: 87% 이상 적중 / 10~20%: 약 73% / 10% 미만: 판단 보류 | 차이가 클수록 확실, 작으면 "차이 불확실"로 표시 |
| 기간 비교 (짧은 기간) | 1일·1주: 차이 50%↑에서만 80% 적중 / 2주: 30%↑ | 짧은 행사는 더 엄격한 기준으로 판정 |
| 기간 길이 조정 | 증감 오차 10.8%p, 붐빔·한산 판단 80% (차이 10%↑면 95%) | 연장 효과를 비례 계산보다 정확히 추정 |
| 요일 구성 | 오차 0.4%p | 요일별 비중은 거의 정확 |
| 프로그램 효과 | 방향 91% (무작위 대조 6%), 크기 ±20%p | 늘지 줄지는 잘 맞히고, 얼마나는 대략 |

**시설별 주간 오차** (학습에 쓰지 않은 기간, `tests/accuracy_by_branch.py`)

| 시설 | 하루 평균 관람객 | 주간 오차 | 월간 오차 | 예측합/실제합 | 평가 방식 |
|---|---|---|---|---|---|
| 미술아카이브 | 585 | **13.1%** | 10.3% | 1.00 | 2025년 월 하나씩 빼고 학습 → 그 달 예측 |
| 남서울미술관 | 363 | 16.7% | 16.7% | 0.93 | 〃 |
| 서소문본관 | 2,401 | 17.3% | 14.4% | 0.92 | 〃 |
| 사진미술관 | 1,050 | 18.1% | 13.9% | 0.91 | 〃 (2025년 5월 개관, 8개월 자료) |
| 북서울미술관 | 1,840 | 23.5% | 13.8% | 1.00 | 〃 (아트북페어 같은 일회성 행사로 일별 오차 큼) |
| 백남준기념관 | 51 | 24.0% | 19.2% | 1.03 | 〃 (관람객 수가 적어 비율 오차가 큼) |
| 국립중앙박물관 | 9,000~11,600 | 16.3~19.8% (평균 18.4%) | 11.4~17.5% | 0.87~1.09 | 그 해 이전 자료로만 학습 → 그 해 예측 (2018·2019·2023·2024) |

- 6개 관 합산 주간 오차 19.0%는 기존 기록(19.0%)과 같습니다.
- 국립중앙박물관 2025년은 관람객이 하루 1만 8천 명 수준으로 급증해, 이전 연도만으로 학습하면 오차 38.7%(예측이 실제의 61%)입니다. 서비스는 최근 8주 실적으로 수준을 맞추는 보정(anchor)을 적용하므로 이 수치는 보정 전 값입니다.

**조건 조합 검증**: 7개 시설 × 계절 4 × 기간 4 + 휴관 8종·목표 6종 + 방향성 → **119/119 통과, 1,884개 점검** (`tests/validate_grid.py`, 상세 `docs/검증_근거.md` 8절)

### 7-3. 참고 추정·공연장
| 항목 | 결과 |
|---|---|
| 참고 추정 전체 규모 | 오차 중앙값 26~35%, 80% 참고구간 실제의 ×0.4~1.7 |
| 참고 추정 월별 배분 | 오차 약 20% |
| 참고 추정 기간 비교 | 데이터 품질 HIGH: 차이 20%↑ 94% 적중 / 그 외 85% |
| 공연장 1회당 예매 관객 | 오차 중앙값 16% |
| 공연장 기간 추정 | 오차 184% → 제공 안 함 |

### 7-4. LG U+ 데이터 활용 범위
| 사용함 | 근거 | 사용하지 않음 | 이유 |
|---|---|---|---|
| 목표층(성별·연령) 순위 | 일치도 0.72 | 관람객 수 추정 | 124곳 상관 0.25 (낮음) |
| 주중·주말 비율 | 실측 1.38배 | 프로그램 효과 | 개막 전후 변화 없음 |
| 방문자 거주지 분포 | 안정성 0.99 | 외국인·경쟁 시설 | 상관 0.07 / −0.02 |

### 7-5. 가상인터뷰
| 항목 | 결과 |
|---|---|
| 실제 관람 여부 구분 | AUC 0.725 (실제 응답 근거 부착) — 인구통계만 쓰면 0.572 |
| 방문 확률 ↔ 실제 관람 경험 | 순위상관 0.42~0.62 |
| 결론 재현성 | 재표본 지지 80% 이상인 결론만 단정 → 패널 간 충돌 29% → 0% |
| 답변 규칙 점검 | 근거·기획안 조건·내부 모순 위반 0% (542건) |
| 사용하지 않는 응답 | 방문 시기(주말 과장 5~18배), 전시 인기 순위(0.10) |

인터뷰 결과는 **관람객 수 예측에 반영하지 않고**, 방해 요인·인지 경로 등 정성 참고로만 제공합니다.

### 7-6. 기능 테스트 (최종본 기준)
| 테스트 | 결과 |
|---|---|
| API 연동 (HTTP·함수·명령줄, 오류 요청 12종, 동시 요청, 비동기) | 38/38 통과 |
| 정밀 검증 44개 케이스 (입력 변형, 독립 재계산, 공연장, 인터뷰) | 926/926 통과 |
| 서비스 검증 18개 케이스 | 224/224 통과 |
| 시연 기능 81개 케이스 (자연어 입력, 반복 동일성, 경계 조건) | 81/81 통과 |
| 조건 논리 | 20/20 통과 |
| 원본 없이 실행 전환 전후 비교 (대표 입력 16개) | 16/16 동일 (이후 표시 오류 2건 수정으로 해당 필드만 변경) |
| 7개 시설 조건 조합 (계절·기간·휴관·목표 + 방향성) | 119/119 통과, 1,884개 점검 |
| 보안 (오류 원문·경로·키 미노출, 유료 대체 기본 꺼짐) | 10/10 통과 |
| 실제 HTTP 호출 (`curl`) | 정상 응답·오류 코드·비동기·동시 3건 모두 정상, 서버 오류 0건 |

API 키가 없는 환경에서도 같은 테스트가 모두 통과합니다 (가상인터뷰만 `UNAVAILABLE`).

---

## 8. 제한 사항

| 항목 | 내용 |
|---|---|
| 처리량 | 1건씩 순차 처리, 1건 15~20초 |
| 검증 환경 | Windows + Python 3.11 (Linux·Docker 미검증) |
| 성별·연령 | 비율만 제공, 20~30대 과소 경향 |
| 가상인터뷰 | API 키 필요, 없으면 `UNAVAILABLE` |
| 보안 | 인증 없음 (내부망용). `examples/`, `assets/data/`에 LG U+ 기반 집계 포함 — 외부 공유 금지 |
