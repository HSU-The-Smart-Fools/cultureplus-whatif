# Frontend 연동 가이드 (Public API P01~P08)

기준: `backend/docs/contract/openapi_v1.3.json`(키·타입·Enum), `CONTRACT.md` v1.3, `examples/*.json`, 그리고 main의 B2 구현(`backend/backend2`).
이 문서는 계약을 바꾸지 않는다. 문서와 OpenAPI가 다르면 OpenAPI가 기준이며, 다른 점은 계약 결함으로 B2에 알려 주세요.

## 0. 현재 상태 (2026-10-23, main 8a7e9ea)

| 항목 | 상태 |
|---|---|
| P01~P08 서버 | 구현됨. B2 Docker E2E(단일 66건·다중 앱 58건)에서 HTTP로 통과 |
| AI | **B1 Fixture(앱 내부 고정 응답)**. 실제 AI 서버는 연결되지 않았다. 모든 응답의 `data_mode`는 `MOCK` |
| 예측 가능한 조건 | `FAC_DEMO_001` / `EXHIBITION` / 2026-11-16~11-29 / SAT,SUN / 14:00~20:00 (= `examples/06`) 하나뿐 |
| CORS | 서버 설정 구현됨(B1 `CorsConfig`, 단위 시험 통과). **실제 Frontend origin으로는 시험하지 않았다** |
| Frontend 코드 | 저장소 main에 없음 |

로컬 실행은 `deploy/backend2/README.md`를 따른다. 기본 Base URL은 `http://127.0.0.1:8080`(`APP_PORT`)이고, 모든 Public 경로는 `/api/v1`로 시작한다.

## 1. 호출 순서

```
P01 GET  /api/v1/planner/options                 화면 선택지(Enum 목록)
P02 GET  /api/v1/facilities?keyword=&facility_type=&region=&predictable=
P03 GET  /api/v1/facilities/{facility_id}
 │
 ├─ (선택) P04 POST /api/v1/plans/structure      설명 속성 후보 + DRAFT Plan
 │
P05 POST /api/v1/simulations/validate            사전 검증(저장 없음)
P06 POST /api/v1/simulations   + Idempotency-Key  실행 접수 → 202
P07 GET  /api/v1/simulations/{id}/status          poll_after_ms 간격으로 반복
P08 GET  /api/v1/simulations/{id}/result          COMPLETED/FALLBACK 이후 1번
```

### 1.1 P04를 생략하는 직접 실행 경로 (기본 경로)

P04/I01은 선택 기능이다(CONTRACT 2장). 설명 속성을 쓰지 않으면 `plan_id`·`plan_version`·`confirmed_attributes`를 **모두 빼고** P05→P06을 호출한다. 서버가 P06에서 새 Plan(version 1, SEALED)을 만든다.

### 1.2 P04를 쓰는 경로

1. P04 요청 = `program_name`, `event_type`, `description` (`examples/04`).
2. 응답(`examples/05`)의 `plan_id`, `plan_version`(항상 1), `attributes[]`(후보, `status=SUGGESTED`)를 받는다.
3. 사용자가 고른 후보의 `attr_id`만 `confirmed_attributes`(문자열 ID 배열, 최대 20개)로 보낸다. 고르지 않으면 `[]`.
4. P05/P06의 `program_name`·`event_type`·`description`은 P04에 보낸 값과 같아야 한다. 고치면 `409 PLAN_CONTENT_CONFLICT` → P04를 다시 호출하거나 1.1의 직접 경로로 실행한다.
5. `plan_id`와 `plan_version`은 둘 다 보내거나 둘 다 빼야 한다(한쪽만 → 400).

> 현재 B1 Fixture는 I01 후보를 **항상 빈 배열**로 준다. 후보 선택 UI는 `examples/05` 형태로 만들되, 빈 배열일 때 "추천 속성 없음"으로 그냥 진행할 수 있어야 한다. P04 장애(502/504)가 나도 사용자는 직접 경로로 실행할 수 있어야 한다.

## 2. ScenarioInput (P05·P06 요청 본문)

`examples/06_simulation_request.json` (MOCK 고정 조건, 현재 예측되는 유일한 입력):

```json
{
  "program_name": "주말 미디어아트 특별전",
  "event_type": "EXHIBITION",
  "description": "주말 오후 실내에서 진행하는 미디어아트 전시",
  "facility_id": "FAC_DEMO_001",
  "start_date": "2026-11-16",
  "end_date": "2026-11-29",
  "operating_schedule": { "days_of_week": ["SAT", "SUN"], "start_time": "14:00", "end_time": "20:00" },
  "fee": { "fee_type": "PAID", "adult_fee_krw": 5000, "child_fee_krw": null, "fee_basis": "PER_PERSON" },
  "indoor_outdoor": "INDOOR",
  "target_audience": { "age_groups": ["20S", "30S"], "gender": null },
  "confirmed_attributes": []
}
```

P04를 쓴 경우 같은 본문에 `"plan_id": "<P04 응답>", "plan_version": 1`을 더하고 `confirmed_attributes`에 고른 `attr_id`를 넣는다.

| 규칙 | 내용 |
|---|---|
| 필수 | `program_name`, `event_type`, `description`, `facility_id`, `start_date`, `end_date`, `operating_schedule`(`days_of_week`, `start_time`, `end_time`) |
| 보내면 안 되는 키 | `data_mode`, `forecast_origin`, `snapshot`, `model_version` 및 스키마에 없는 모든 키 → 400 |
| null 금지 | `fee: null`, `target_audience: null` → 400. 필요 없으면 키를 뺀다. `indoor_outdoor: null`은 허용 |
| 형식 | 날짜 `YYYY-MM-DD`, 시각 `HH:mm`(00:00~23:59), 금액은 0 이상의 정수(원) |
| 배열 | 중복 값 → 400(서버가 조용히 지우지 않는다). 요일·연령대 순서는 서버가 정렬한다 |
| `closed_dates` | 선택. `operating_schedule.closed_dates`(`examples/27`). **MOCK에서 비어 있지 않으면 고정 조건이 바뀐 것이라 예측 불가(UNSUPPORTED_MOCK_SCENARIO)가 계약상 정답**이다(아래 6장 주의 참고) |
| Enum | P01 응답 값을 그대로 쓴다(`event_types`, `fee_types`, `fee_bases`, `indoor_outdoor`, `age_groups`, `days_of_week`, `genders`, `facility_types`) |

## 3. P05 사전 검증

응답 `examples/07`(가능), `examples/24`(업무 오류). 업무 오류는 **HTTP 200 + `valid=false`**로 온다(400이 아니다).

| 필드 | 의미 | 화면 |
|---|---|---|
| `valid` | 차단 `issues`가 없음. `valid=true`는 `facility_supported=true`와 `predictable=true`를 포함한다 | `true`일 때만 실행 버튼 활성 |
| `facility_supported` | B1 승인 시설이면서 AI가 지원하는 시설 | `false`면 "이 시설은 아직 예측을 지원하지 않습니다" |
| `predictable` | 이 시설·기간·조건을 AI가 예측할 수 있는지 | `false`면 `issues`의 코드를 보여 준다 |
| `issues[]` | 실행을 막는 문제(`code`, `message`, `field`) | `field`로 입력 칸 강조 |
| `warnings[]` | 막지 않는 안내(예: `MOCK_ONLY`, `PRICE_AMOUNT_UNKNOWN`, `CLOSED_DATE_NOT_OPERATING_DAY`) | 실행은 허용, 문구 표시 |
| `inputs[]` | 입력 항목별 반영 여부(`APPLIED`/`STORED`/`NOT_APPLICABLE` + `reason_code`) | "예측에 반영되지 않는 입력" 안내에 사용 |
| `data_snapshot_id`, `model_version` | 로컬 업무 오류가 있으면 `null` | 표시용 |

- `issues`의 업무 오류 예: `NO_OPERATING_DAY`, `CLOSED_DATE_OUT_OF_PERIOD`, 날짜 역전, FREE에 양의 금액 등(CONTRACT 1장).
- P05는 아무것도 저장하지 않는다. 같은 입력으로 몇 번 불러도 된다.
- 404 `FACILITY_NOT_FOUND`, 409 Plan 충돌, 422 `UNCONFIRMED_ATTRIBUTES`, 502/504 AI 장애는 HTTP 오류로 온다(7장).

## 4. P06 실행 접수

### 4.1 Idempotency-Key

| 규칙 | 내용 |
|---|---|
| 형식 | 헤더 `Idempotency-Key`, 8~100자, `^[A-Za-z0-9_-]+$`. 없거나 형식이 틀리면 400 |
| 생성 | 사용자의 "실행" 의도 1건마다 UUID 1개(`crypto.randomUUID()`) |
| 보관 | **요청을 보내기 전에** key와 요청 본문을 브라우저 저장소에 쓴다(9장) |
| 재사용 | 네트워크 오류·응답 시간 초과·응답을 못 받은 새로고침 → **같은 key + 같은 본문**으로 다시 보낸다. 서버는 최초 202를 그대로 돌려준다 |
| 새 key | 사용자가 입력을 바꾸거나 "다시 실행"을 명시적으로 눌렀을 때만 |
| 같은 key + 다른 본문 | `409 IDEMPOTENCY_CONFLICT`(`examples/22`) |
| 사용된 Plan + 새 key | `409 PLAN_ALREADY_USED` → P04로 새 Plan을 받거나 직접 경로로 실행 |

- 서버는 정규화한 본문으로 비교한다. 객체 키 순서나 요일 배열 순서만 다르면 같은 요청으로 본다(B2 HTTP 시험으로 확인함).
- 접수 전에 거절된 요청(400/404/409/422/502/504)은 key를 소비하지 않는다. 입력을 고친 뒤 같은 key를 써도 되지만, 새 key가 단순하다.

### 4.2 202 응답 (`examples/08`)

```json
{
  "simulation_id": "SIM_...", "plan_id": "PLN_...", "status": "QUEUED", "data_mode": "MOCK",
  "forecast_origin": "2026-10-14", "poll_after_ms": 2000,
  "status_url": "/api/v1/simulations/SIM_.../status",
  "result_url": "/api/v1/simulations/SIM_.../result",
  "created_at": "2026-10-14T12:00:00+09:00"
}
```

- `simulation_id`를 바로 저장한다. 고정 ID(`SIM_DEMO_001`)는 예시에만 있고 서버는 요청마다 새 ID를 준다.
- `status_url`, `result_url`은 경로만 있다. Base URL을 앞에 붙여 쓴다.
- `poll_after_ms`만큼 기다린 뒤 P07을 처음 호출한다.
- 202는 "접수됨"이다. 이후 AI 장애가 나도 접수는 취소되지 않고 P07의 `FAILED`로 나타난다.

## 5. P07 상태 조회 (polling)

```js
async function poll(id) {
  let wait = accepted.poll_after_ms;               // 202의 값부터
  for (;;) {
    await sleep(wait);
    const s = await getJson(`/api/v1/simulations/${id}/status`);
    render(s.status, s.progress, s.current_step, s.steps);
    if (s.poll_after_ms === 0) return s;            // 종료 상태(COMPLETED/FALLBACK/FAILED/UNSUPPORTED)
    wait = s.poll_after_ms;
  }
}
```

| `status` | 의미 | 다음 동작 |
|---|---|---|
| `QUEUED` | 접수됨, AI 작업 대기 | 계속 조회 |
| `RUNNING` | 예측 중 또는 결과 저장 중(`current_step=SAVE_RESULT`, progress ≤ 99) | 계속 조회 |
| `COMPLETED` | 결과 저장 완료, progress=100 | P08 호출 |
| `FALLBACK` | 검증된 대체 모델로 완료 | P08 호출, "대체 모델" 안내(`fallback_reason_code`) |
| `FAILED` | 실패. `error.code`에 원인(예: `AI_TIMEOUT`, `examples/23`) | P08을 부르지 않는다. 원인·request_id 표시 |
| `UNSUPPORTED` | 이 조건은 예측 불가. `error.code`는 항상 원인 4개 중 하나(`UNSUPPORTED_FACILITY`, `OUT_OF_SUPPORTED_RANGE`, `UNSUPPORTED_MOCK_SCENARIO`, `UNSUPPORTED_TARGET_WEEK`) | P08을 부르지 않는다. "예측 지원 범위 밖" 표시, 원인별 문구 |

- 간격은 서버가 준 `poll_after_ms`를 따른다(현재 진행 중 2000ms, 종료 0). 임의로 더 짧게 조회하지 않는다.
- **화면 60초 안내**: 60초가 지나도 진행 중이면 "아직 실행 중입니다" 안내만 하고 조회를 계속한다. 자동 재실행(새 P06)은 하지 않는다. 서버 deadline은 접수 후 180초이며, 넘으면 서버가 `FAILED + AI_TIMEOUT`으로 바꾼다.
- `progress`는 줄어들지 않는다. `RUNNING`에서 100은 나오지 않는다.
- `steps[]`는 항상 `DISPATCH → PREDICT → SAVE_RESULT` 3개다. `QUEUED`(모두 `PENDING`)와 단계 정보가 없는 `RUNNING`의 표시는 B2 구현 기준이다(`CONTRACT_OPEN_ITEMS.md`). steps 모양에 의존한 분기를 만들지 말고 `status`로 분기한다.
- worker는 AI가 허용 원인과 함께 `UNSUPPORTED`를 주면 바로 `UNSUPPORTED`로 끝낸다(`progress`는 마지막 값, `current_step=null`, `poll_after_ms=0`). steps는 `FAILED`와 같은 모양이다(AI가 준 실패 단계, 없으면 `PREDICT`: `COMPLETED·FAILED·SKIPPED`). AI가 원인 없이 또는 허용 목록 밖 원인으로 UNSUPPORTED를 주면 `FAILED` + `AI_RESPONSE_INVALID`가 된다(CONTRACT 5장 O-02). 1.3.1 이전에 원인 없이 저장된 UNSUPPORTED도 조회 시 `FAILED` + `AI_RESPONSE_INVALID`로 보인다(O-05 기존 행). deadline(180초)을 넘긴 뒤 도착한 UNSUPPORTED는 `FAILED AI_TIMEOUT`이 된다. 실제 AI와는 아직 시험하지 않았다(Stub 검증).
- 404 `SIMULATION_NOT_FOUND`: 저장해 둔 ID가 없는 경우(다른 DB·초기화). 저장소에서 지우고 처음 화면으로.

## 6. P08 결과

`COMPLETED`/`FALLBACK`을 본 직후 호출하면 200이 보장된다(결과 저장과 완료 전환이 한 트랜잭션). 응답 예: `examples/11`.

| 응답 | 의미 | 처리 |
|---|---|---|
| 200 | `SimulationResult`(저장된 결과, 다시 계산하지 않음) | 결과 화면 |
| 409 `RESULT_NOT_READY` | 아직 `QUEUED`/`RUNNING` (`examples/19`) | P07 조회로 돌아간다 |
| 422 | `UNSUPPORTED` 종료. `error.code`는 P07 `status.error.code`와 같다(기본값 없음, O-05) | 예측 불가 안내, 원인별 문구 |
| 500 `SIMULATION_FAILED` | `FAILED` 종료. 원인은 P07 `error.code`에 있다 | 원인은 P07 응답으로 표시 |
| 404 `SIMULATION_NOT_FOUND` | 없는 ID | 저장소 정리 |

P08은 502/504를 돌려주지 않는다(계약). 같은 ID를 몇 번 조회해도 같은 결과다.

### 6.1 결과 화면 문구 (CONTRACT 6·6A, ACCEPTANCE E22·E27)

| 값 | 표시 |
|---|---|
| `weekly_predictions[].with_program.estimate` | After. "예측값(점추정)". `target_definition.point_estimate_type`이 `MEDIAN`일 때만 "중앙값"이라고 쓸 수 있다 |
| `weekly_predictions[].baseline`, `baseline.period_total` | Before. "같은 모델에서 신규 프로그램 조건을 뺀 예측" |
| `comparison.absolute_change`, `percent_change` | "프로그램 조건 유무에 따른 예측 차이". **"순증 방문객", "인과효과" 금지**(`is_causal_effect=false`) |
| `period_summary.*_total` | "운영 주차 방문량 합계". 행사 참가자 수·고유 인원으로 표시하지 않는다. 주차 전체를 합하므로 `requested_*`와 `aggregated_*` 기간을 함께 보여 준다 |
| `null` 값 | **0이나 0%로 그리지 않는다.** 옆의 `reason_code`(예: `BASELINE_UNAVAILABLE`, `ZERO_BASELINE`, `MOCK_INTERVAL_NOT_VALIDATED`)로 이유를 표시 |
| 구간 `lower`/`upper` | 둘 다 수치일 때만 표시. MOCK은 모두 null |
| After 구간을 Before 기준으로 바꾼 값 | 화면 계산은 가능하나 "증감률 예측구간"이라고 부르지 않는다("After 구간을 Before 기준으로 환산한 참고 범위") |
| 숫자 | 방문량은 실수로 온다. 정수 반올림은 화면에서만. 퍼센트는 서버 값(소수 둘째 자리) 그대로 |
| `limitations[]` | 코드와 `message`를 결과 하단에 그대로 나열 |
| `unavailable_metrics[]` | 제공되지 않은 지표와 이유 |

### 6.2 MOCK 경고

`data_mode`가 `MOCK`이면(P02·P03·P04·P05·P06·P07·P08 모두 이 필드가 있다) 화면 상단에 고정 배너를 둔다.

> 연동 시험용 가상 수치입니다. 모델 예측이나 검증 결과가 아닙니다.

문구 근거: P05 `warnings[].MOCK_ONLY` = "연동 시험용 가상 수치입니다.", P08 `limitations[].MOCK_ONLY` = "연동 시험용 가상 수치이며 모델 예측이나 검증 결과가 아님". 서버가 준 `message`를 그대로 보여 줘도 된다. MOCK 결과에서 `input_application`의 `APPLIED`는 "고정 예시 선택에 쓰였다"는 뜻(`MOCK_FIXTURE_NOT_MODEL`)이지 모델 반영이 아니다.

## 7. 오류 처리

모든 오류 본문은 `ApiError`다.

```json
{ "error": { "code": "IDEMPOTENCY_CONFLICT", "message": "IDEMPOTENCY_CONFLICT", "field": null, "details": {}, "request_id": "REQ_..." } }
```

분기는 **HTTP 상태 + `error.code`**로 한다. `message`는 사용자 문구가 아니다(현재 대부분 코드와 같다). 사용자 문구는 Frontend가 코드별로 정한다.

| HTTP | `error.code` | 나오는 API | 사용자 처리 |
|---|---|---|---|
| 400 | `VALIDATION_ERROR` | P02, P04, P05, P06 | `field`의 입력 칸 강조. 형식·필수값·Enum·미등록 키·헤더 오류 |
| 404 | `FACILITY_NOT_FOUND` | P03, P05, P06 | 시설 다시 선택 |
| 404 | `PLAN_NOT_FOUND` | P05, P06 | Plan 정보 지우고 P04 다시 또는 직접 경로 |
| 404 | `SIMULATION_NOT_FOUND` | P07, P08 | 저장된 ID 삭제, 처음 화면 |
| 409 | `PLAN_CONTENT_CONFLICT` | P05, P06 | "설명이 바뀌었습니다. 속성을 다시 확인하세요" → P04 다시 |
| 409 | `PLAN_VERSION_CONFLICT` | P05, P06 | P04 다시 |
| 409 | `PLAN_ALREADY_USED` | P06 | 이미 실행한 Plan. 새 Plan 또는 직접 경로 |
| 409 | `IDEMPOTENCY_CONFLICT` | P06 | 같은 key에 다른 입력. 새 key로 실행할지 사용자 확인 |
| 409 | `RESULT_NOT_READY` | P08 | P07 조회 계속 |
| 422 | `INVALID_SCENARIO` | P06 | `details.issues`를 P05 `issues`처럼 표시 |
| 422 | `UNCONFIRMED_ATTRIBUTES` | P05, P06 | 속성 선택 초기화 |
| 422 | `UNSUPPORTED_FACILITY`, `OUT_OF_SUPPORTED_RANGE`, `UNSUPPORTED_MOCK_SCENARIO` | P06, P08 | "예측 지원 범위 밖" |
| 422 | `UNSUPPORTED_TARGET_WEEK` | P08 (P07 `status.error`) | "일부 대상 주차는 예측할 수 없습니다" |
| 500 | `INTERNAL_ERROR` | 전체 | 잠시 후 다시 시도 + request_id 표시 |
| 500 | `SIMULATION_FAILED` | P08 | P07 `error.code`로 원인 표시 |
| 502 | `AI_UNAVAILABLE`, `AI_RESPONSE_INVALID` | P04, P05, P06 | 접수되지 않음. 잠시 후 같은 key로 다시 시도 가능. P04면 직접 경로 안내 |
| 504 | `AI_TIMEOUT` | P04, P05, P06 | 위와 같음 |

- P06에서 502/504가 오면 Simulation은 만들어지지 않았다(key 미소비). 같은 key·같은 본문 재전송이 안전하다.
- 응답을 아예 못 받았으면(네트워크 끊김) 접수됐는지 알 수 없으므로 반드시 **같은 key·같은 본문**으로 재전송한다.
- 프레임워크 오류도 `ApiError`로 온다(CONTRACT 8장): 정의되지 않은 경로 404 `ROUTE_NOT_FOUND`(리소스 없음 `*_NOT_FOUND`와 구분), 허용되지 않은 메서드 405 `METHOD_NOT_ALLOWED`(`Allow` 헤더 유지), Accept 협상 실패 406 `NOT_ACCEPTABLE`, JSON이 아닌 Content-Type 415 `UNSUPPORTED_MEDIA_TYPE`(P04~P06). 모두 화면 버그·잘못된 호출이므로 사용자에게는 일반 오류 + request_id만 보여 준다. 프록시 등 앱 앞단의 오류는 `ApiError`가 아닐 수 있으니 본문이 없어도 깨지지 않게 하고, request_id는 응답 헤더에서도 읽는다.

## 8. request_id

- 모든 응답 헤더 `X-Request-Id`에 요청 ID가 있다(CORS로 노출됨). 오류 본문의 `error.request_id`와 같다.
- 요청에 `X-Request-Id`를 보내면 형식(`^[A-Za-z0-9_-]{1,100}$`)이 맞을 때 서버가 그대로 쓴다. 아니면 `REQ_` + 32자 ID를 만든다. 보내지 않아도 된다.
- 오류 화면에 request_id를 작게 표시하고 "문의 시 이 번호를 알려 주세요"로 안내한다. 서버 로그는 이 값으로 찾는다.
- P07 `status.error.request_id`는 **최초 P06 요청의 ID**(작업 추적용)이고, P07 응답 헤더의 `X-Request-Id`는 그 조회 요청의 ID다. 두 값은 다를 수 있다.

## 9. 새로고침 후 복원

별도 목록 API는 없다(CONTRACT 8장). Frontend가 현재 브라우저 저장소(`localStorage`)에 보관한다.

| 시점 | 저장할 것 |
|---|---|
| P06 보내기 직전 | `{ idempotency_key, request_body, saved_at }` |
| 202 받은 직후 | 위 + `simulation_id`, `status_url`, `result_url` |
| 종료 상태 | 위 + 마지막 `status` |

복원 순서:
1. `simulation_id`가 있으면 P07 → 진행 중이면 polling 재개, `COMPLETED`/`FALLBACK`이면 P08, `FAILED`/`UNSUPPORTED`면 그 화면.
2. `simulation_id`가 없고 key와 본문만 있으면(응답 전 새로고침) **같은 key·같은 본문으로 P06 재전송** → 최초 202를 받아 1로 간다. 본문을 바꾸면 409가 된다.
3. P07/P08이 404면 저장값을 지운다.

결과는 서버에 저장된 값이 그대로 돌아오므로(시설 이름 변경·모델 변경에도 불변) 다시 계산하거나 캐시를 덮어쓸 필요가 없다. 로그인 없는 MVP라 다른 브라우저와 이력이 공유되지 않는다.

## 10. CORS

| 항목 | 값 (B1 `CorsConfig`) |
|---|---|
| 허용 출처 | 환경변수 `WHATIF_CORS_ALLOWED_ORIGINS`(쉼표 구분, 정확한 origin). **기본은 비어 있어 모든 교차 출처 요청이 403** |
| 적용 경로 | `/api/**` |
| 메서드 | `GET`, `POST`, `OPTIONS` |
| 요청 헤더 | `Content-Type`, `Idempotency-Key`, `X-Request-Id` |
| 노출 헤더 | `X-Request-Id` |
| 인증 정보 | 쓰지 않음(`credentials: 'omit'` 또는 기본값). 쿠키 없음 |
| preflight 캐시 | 3600초 |

설정 예(`deploy/backend2/.env`):

```
WHATIF_CORS_ALLOWED_ORIGINS=http://localhost:5173,http://127.0.0.1:5173
```

- origin은 scheme·host·port까지 정확히 같아야 한다(`localhost`와 `127.0.0.1`은 다르다). 끝에 `/`를 붙이지 않는다.
- 바꾼 뒤 `docker compose up -d`로 앱을 다시 만든다.
- Frontend 개발 서버의 프록시로 같은 출처처럼 호출하면 CORS 설정이 필요 없다.

## 11. 지원하지 않는 것

실행 취소, Simulation 목록·이력, Plan 수정, 로그인·사용자별 이력, SSE/WebSocket 알림, 결과 재계산, 페이지네이션은 계약에 없다. 이 기능을 전제로 화면을 만들지 않는다.

## 12. 현재 MOCK에서 알아 둘 것

- 예측되는 입력은 `examples/06` 조건 하나다. 다른 예측 조건은 P05 `predictable=false + UNSUPPORTED_MOCK_SCENARIO`, P06 422 `UNSUPPORTED_MOCK_SCENARIO`로 거절된다(CONTRACT 1장 MOCK 고정 조건 항목, B1 Fixture 판정, B2 HTTP 시험으로 확인).
- `STORED` 필드(`program_name`, `description`, `fee`, `indoor_outdoor`, `target_audience`)만 바꾸면 같은 가상 수치가 나온다(CONTRACT 1장).
- MOCK 결과 수치: Before 17200 → After 19900, +2700, +15.7% (`examples/11`, ACCEPTANCE E05).
