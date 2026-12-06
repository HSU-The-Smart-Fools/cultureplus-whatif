# Python v3.2 선택 확장 계약 — 로컬 구현

이 문서는 기존 Python 소스 변경 없이 사용하는 백엔드·웹 확장 계약이다. 실제 LLM 연결이나 모델 정확도 검증 완료를 의미하지 않는다. 기본 Fixture, 승인 REAL Manifest, 기존 공개 결과 버전 및 기존 요청은 유지한다.

## 요청과 기능 탐색

기존 P04 URL과 입력은 유지한다. P05/P06 시나리오에 아래 선택 객체를 추가한다. 입력 정책 API `/api/v1/planner/input-policy`의 `ai_options_supported=true`인 경우에만 사용한다. `interview_llm_configured`는 설정 존재 여부이며 모델 건강성이나 응답 품질 보장이 아니다.

```json
{
  "ai_options": {
    "interview": true,
    "n_personas": 8,
    "goal_visitors": 30000
  }
}
```

| 필드 | 규칙 |
|---|---|
| ai_options | 생략/null이면 기존 계약. 객체가 있으면 확장 응답에 동의한 요청으로 처리 |
| interview | 선택 boolean, 생략/null은 false. 문자열 boolean은 거부 |
| n_personas | interview=true일 때만 허용, 정수 4~24, 생략 시 8. 소수·문자열은 거부 |
| goal_visitors | 선택 정수 1~1,000,000,000. 목표층 선택 여부에 따라 Python의 `총 관람객` 또는 `목표층 인원` 목표로 해석 |

오류는 기존 400 입력 오류로 처리한다. 미지원 실행 경로는 400/422로 거부하며 값을 조용히 무시하지 않는다. 정규화된 옵션을 DB 요청/시나리오에 저장하고 멱등성 비교에 포함한다. 다른 옵션으로 같은 Idempotency-Key를 재사용하면 기존 409 충돌 규칙을 적용한다.

Python 요청은 기존 `facility`, `period`, `closed`, `program_name`, `description`, `fee`, `goal` 구조를 사용한다. 목표층과 목표 수는 기존 Python `goal` 파서로 전달한다. 1~99명은 같은 정수를 3자리 0 채움으로 표기하여 Python의 3자리 이상 숫자 문법과 맞춘다. 목표 확률이나 예상 인원을 백엔드에서 계산하지 않는다.

## P08 확장과 저장

최상위 `1.4.0-python-sync-compat.2` 및 시험 전용 `1.4.0-python-sync-compat.local-test.2`를 유지한다. 선택 객체를 보낸 경우에만 내부 `ai_insights.contract_version=python-ai-insights.2`를 사용한다. 기존 `python-ai-insights.1` 결과는 변경하지 않는다. 기존 닫힌 `plan.scenario` 출력에는 옵션을 추가하지 않고 아래 `extensions.request`에 명시한다.

합성 예시(실제 AI 응답 아님):

```json
{
  "contract_version": "python-ai-insights.2",
  "extensions": {
    "contract_version": "python-ai-extensions.1",
    "independently_verified": false,
    "interview_disclaimer": "본 인터뷰는 AI가 생성한 가상 응답이며, 실제 이용자를 대상으로 실시한 설문조사가 아닙니다.",
    "request": {"interview": true, "n_personas": 8},
    "blocks": {
      "interview": {
        "status": "UNAVAILABLE",
        "reason_code": "LLM_NOT_CONFIGURED",
        "meaningful": false,
        "n_personas": 0,
        "answers": [],
        "summary": {}
      }
    },
    "availability": {
      "interview": "PROVIDED_ALLOWLISTED_FIELDS_ONLY",
      "goal_probability": "NOT_REQUESTED",
      "simulation.target_audience": "NOT_RETURNED_OR_NOT_CALCULABLE",
      "recommended_plan": "NOT_RETURNED_OR_NOT_CALCULABLE",
      "decision_card": "WITHHELD_UNREVIEWED_FREE_TEXT",
      "segments": "NOT_RETURNED_OR_NOT_CALCULABLE",
      "simulation.lgu_insights": "NOT_RETURNED_OR_NOT_CALCULABLE"
    }
  }
}
```

`PROVIDED_ALLOWLISTED_FIELDS_ONLY`는 상태 객체도 제공됐다는 뜻이다. 인터뷰 성공 판정은 추가로 `status=COMPLETED && meaningful=true`를 요구한다. 인터뷰 미요청은 DISABLED/NOT_REQUESTED, LLM 미설정은 UNAVAILABLE/LLM_NOT_CONFIGURED, Python mock은 UNAVAILABLE/MOCK_PROVIDER이다. 연결 실패·시간 초과는 PROVIDER_UNAVAILABLE/INTERVIEW_TIMEOUT으로 구분한다. 원본 예외나 provider 오류 본문은 공개하지 않는다.

선택 블록이 없거나 검증에 실패하면 해당 블록만 availability로 보류하고 기본 방문객 예측을 유지한다. 공식 예측 구간 null 정책, AI 참고 구간과 공식 구간의 구분, 기간/주차 합계 불일치 고지는 유지한다. 저장 JSON을 읽을 때 같은 허용 목록으로 다시 검사한다. 결과는 실행 시점의 버전을 유지하며 런타임 설정 변경으로 재해석하지 않는다.

## 기능별 허용 범위

| Python 기능 | 이번 공개 범위 | 보류/제한 |
|---|---|---|
| interview / n_personas | 선택 입력, 사용 불가 상태, 추후 local provider의 검증된 답변 형식 | 실제 LLM 미연결. mock 답변은 공개하지 않음. 이름/페르소나 ID/가중치/twin 근거/거주지 등 삭제 |
| goal_probability | goal, what, predicted, probability_pct, 허용된 reading | 원본 method/validation 주장 삭제, 독립 검증된 확률로 표시하지 않음 |
| simulation.target_audience | label, share_pct, baseline, with_program, visitor_weighted의 같은 숫자 필드 | LG 구성비 적용 참고 추정. 공식 목표층 실측이나 검증된 인과효과가 아님 |
| recommended_plan | 상태·tier A·허용된 verdict·기간·운영일수·현재/추천 숫자 비교 | 자유 서술 actions/changes/optional/notes 삭제. 자동 입력 적용 없음. 과거 날짜 후보는 별도 경고 |
| segments | sample_quality=OK인 연령·성별 12개 이하 집단의 비율 | LOW 표본은 `WITHHELD_LOW_SAMPLE`로 보류(아래), `sample_note`는 공개하지 않음. 알 수 없는 sample_quality·집단은 `WITHHELD_UNSUPPORTED_SHAPE_OR_SCOPE`. 비율을 백엔드에서 인원으로 환산하지 않음 |
| simulation.lgu_insights | 시/군/구 단위 이름과 비율, 서울/서울 외 비율 | 시설 내부 ID·코드·원본·peers·세부 근거 삭제. 공개 허용 여부는 배포 전에 별도 확인 필요 |
| decision_card | 미지원 사유 표시 | 모델·LG·인터뷰 자유 문구 혼합이며 의미/출처 심사가 끝나지 않아 계속 보류 |

### 표본 부족 보류 `WITHHELD_LOW_SAMPLE`

`segments.sample_quality=LOW`(이 시설·기간의 LG U+ 성·연령 표본 2,000명 미만)이면 같은 표본으로 계산한 값을 "참고용"으로도 내지 않는다. LG 공개 설정(`whatif.ai.lg-insights.public-release`)과 무관하게 항상 적용한다. 총 관람객 기준 값은 그대로 둔다.

| 블록 | LOW일 때 |
|---|---|
| `extensions.segments` | 보류, `WITHHELD_LOW_SAMPLE` |
| `extensions.simulation.target_audience` | 보류, `WITHHELD_LOW_SAMPLE` |
| `extensions.goal_probability` | `what="목표층 인원"`이면 보류, `WITHHELD_LOW_SAMPLE`. `총 관람객`이면 유지 |
| `extensions.recommended_plan` | 목표가 목표층(`goal_probability.what` 또는 `duration_options.what`이 `목표층 인원`, 또는 `best_windows.objective=target`)이면 블록 보류, `WITHHELD_LOW_SAMPLE`. 아니면 블록은 두고 `result.current/recommended.target_visitors`, `result.target_change_pct`, `lg_comparison`(LG 성·연령 기반 목표층 비중 `current_pct`/`alternative_pct`)만 삭제. 참여자·날짜 추천은 유지 |
| `blocks.best_windows` (L1) | `objective=target`이면 보류, `WITHHELD_LOW_SAMPLE` |
| `blocks.duration_options` (L1) | `what="목표층 인원"`이면 보류(`goal_advice` 포함), `WITHHELD_LOW_SAMPLE` |
| `extensions.decision_card` | "누가 올까 / 목표층 규모" 행과 `basis=LG_REFERENCE`인 기간·목표·기간 길이 행 제외. "어디에·무엇으로 알릴까"(LG 배후지, 성·연령 아님)는 유지 |

- 원래 사유가 반환 안 됨(`NOT_RETURNED…`)이나 형식 불일치(`WITHHELD_UNSUPPORTED_SHAPE_OR_SCOPE`)면 그 사유를 유지한다. 공개 대상이던 블록만 `WITHHELD_LOW_SAMPLE`로 바뀐다.
- 저장 결과 재검증: `WITHHELD_LOW_SAMPLE`은 위 블록에서만, 그리고 `extensions.availability.segments`가 `WITHHELD_LOW_SAMPLE`일 때만 정상값이다. segments가 LOW인데 목표층 값(target_audience, 목표층 goal_probability, `objective=target` best_windows, 목표층 duration_options, 추천안의 target 필드·`lg_comparison`, 목표층 목표의 추천안, LG 기반 판단표 행)이 저장돼 있으면 거절한다.
- aiOptions가 없는 기존 계약(python-ai-insights.1)에도 L1 두 블록(best_windows objective=target, duration_options 목표층 인원·goal_advice)에 WITHHELD_LOW_SAMPLE을 적용한다. v1 저장값에는 LOW 근거가 없어 DB 직접 조작은 재검증으로 구별할 수 없다.

`goal_probability.what`은 반드시 보존한다. 목표층 목표와 전체 목표를 혼동하지 않는다. 권장안·지역·구성비도 AI가 반환한 허용 필드만 전달하며 결측값이나 분석값을 새로 생성하지 않는다.

## 인터뷰 격리와 추후 연결

1. 기본 방문객 예측용 Python `/simulate`에는 항상 `interview=false`를 보낸다. 미요청일 때 인터뷰 생성 호출 자체를 하지 않는다.
2. 명시적으로 요청하고 별도 설정이 있을 때만, **다른 프로세스/포트**의 Python `/simulate`에 `interview=true`, `n_personas`를 보낸다. 기존 Python 전체 요청 lock 때문에 같은 프로세스를 쓰면 인터뷰 지연이 후속 방문객 예측까지 막는다.
3. 두 번째 프로세스도 기존 모델 계산을 수행하는 비용이 있다. 모델·원본 소스는 변경하지 않는다. 필요한 자원과 실제 LLM 처리 시간은 후속 시험 대상이다.
4. 선택 작업 예산 30초(허용 최대값, 2026-11-24 20초에서 변경: OpenAI gpt-6-luna 24명+목표층이 20초 근처). 전체 작업 deadline의 남은 시간을 넘지 않는다. 시간 초과는 그 요청에만 적용되며 다음 요청은 인터뷰를 다시 보낸다(Python 보조 프로세스가 계산을 마쳐 저장한 응답이면 바로 완료). 방문객 예측 프로세스와 결과 저장은 유지한다. timeout 후 Python 보조 프로세스의 계산이 즉시 중단됐다고 주장하지 않는다.
5. 정상 REAL에서는 기존 Manifest/출력 승인 조건을 통과한 뒤 `whatif.ai.interview-base-url`을 별도 loopback Python 주소로 설정한다. Fixture나 BAI-1.1 경로를 대체하지 않는다.
6. 로컬 시연의 OpenAI 호환 URL/모델 설정과 별도 Python 프로세스 구성은 `deploy/local-ai-demo/LOCAL_LLM.md`를 따른다. 현재 기본 네트워크 격리를 유지하며 외부 API/자동 유료 fallback은 사용하지 않는다. URL은 완전한 `/v1/chat/completions` 경로이다.

기존 Worker lease/version, 체크포인트, 결과 저장 트랜잭션 및 불확실한 `/simulate` 자동 재전송 금지 정책은 유지한다. PostgreSQL 스키마 변경은 없다. 인터뷰의 COMPLETED 합성 테스트는 계약 경로 검사이며 실제 LLM이나 실제 이용자 설문 검증이 아니다.

## 채택안 확장 (2026-11-27)

| 항목 | 내용 |
|---|---|
| `ai_options.venue` | 선택. 홀(공간) 이름 1~100자. `FAC_SAC`·`FAC_SEJONG`은 필수, `FAC_NMK`는 선택(없으면 행사 종류로 전시실·극장 용). 허용 이름은 `OfficialFacilityMapping.VENUES`(Python `assets/evidence/adopted_meta.json`과 같은 이름). 없는 이름·누락은 P05/P06에서 `OUT_OF_SUPPORTED_RANGE`(field `ai_options.venue`) |
| `ai_options.genre` | 선택. 기획안 세부 유형 1~40자, 허용 이름·대응 event_type 은 `OfficialFacilityMapping.GENRES`(16개). event_type 과 맞지 않거나 채택 시설이 아니면 `OUT_OF_SUPPORTED_RANGE`(field `ai_options.genre`). Python 에 `genre` 로 전달 |
| 시설 | `FAC_SAC`(SAC_예술의전당)·`FAC_SEJONG`(SEJONG_세종문화회관) 추가. 이 두 곳과 `FAC_NMK`는 `PERFORMANCE`·`EDUCATION`도 허용(결과 스키마 python-sync-compat-1.json event_type 에도 추가). 1월 1일 정기 휴관 규칙은 공연장 2곳에 적용하지 않음 |
| Python 요청 | 위 3곳만 `venue`·`event_type`·`time`(`HH:MM~HH:MM`)을 추가로 보냄. 그 밖의 시설 요청은 기존과 같음 |
| core 의미 | 3곳의 `period_reported.before`=0, `after`=`program_participants`=선택 홀의 예상 관람객 중앙값. 주차 값은 운영일 비례 배분 |
| `extensions.blocks.adopted` | Python `result.adopted`(version `adopted-2026-11-27`)를 값 검사 후 그대로 전달: 키 문자 집합, 문자열 `safe()`(URL·이메일·경로·전화·키 금지, 800자), 유한 숫자, 깊이 ≤6, 배열 ≤60, 객체 ≤40키, 값 4,000개. 모르는 버전·위반은 `WITHHELD_UNSUPPORTED_SHAPE_OR_SCOPE`. 이전에 저장된 결과(adopted 없음)도 그대로 읽음 |
| LG 공개 게이트 | `whatif.ai.lg-insights.public-release=false`(기본)이면 `adopted.audience_fit` 전체와 `adopted.schedule_design`의 LG 비중(`lg_weekday_share_pct`·`time_of_day`·행별 `lg_weekly_share_closed_pct`)·LG 근거 추천을 `WITHHELD_CONFIDENTIAL_OR_MIXED_PROVENANCE`로 숨김. 모델만으로 계산한 운영일수 재예측 행은 유지 |
| 인터뷰 공급자 | `gemini:gemini-*` 허용 추가(기본 Gemini, OpenAI 경로 유지) |
| 시연 과거 날짜 | 시연 실행기 전용 `DEMO_ALLOW_PAST=true`(compose.yml, 기본 false)이면 JVM 속성 `whatif.demo.allow-past` 가 켜져 채택 시설 3곳에 한해 forecast_origin 이전 시작일을 허용(DemoBundle 사전 검사·PythonSyncPublicContract). 일반 실행기는 이 속성을 설정하지 않음. 허용 기간 자체는 policy.json test_window_first/last |
