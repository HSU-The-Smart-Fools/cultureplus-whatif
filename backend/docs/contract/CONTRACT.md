# CulturePlus 시뮬레이터 개발 계약 v1.3.1

작성일 2026-10-12. v1.2의 실행 정책(입력 검증·Plan·멱등성·DB worker·저장 후 완료)을 그대로 두고, Before(baseline) 정의와 그 결과 검증 계약만 바꾼 개발 기준이다. 팀원의 승인이나 실제 서버 구현 완료를 뜻하지 않는다. 기존 Backend2 구현은 폐기하고 새 계약으로 구현한다.

## 적용 순서

JSON 키·타입·required·nullable·Enum은 openapi_v1.3.yaml(JSON은 동일 내용)이 기준이다. 아래 의미 규칙과 Word 통합설계서 v1.3 부록 D는 동일한 계약이다(1.3.1 변경분은 설계서 반영 대기, CHANGES.md). 예시는 Schema를 대체하지 않는다. 문서와 Schema가 충돌하면 조용히 임의 해석하지 말고 계약 결함으로 기록하여 함께 수정한다. 구버전 스키마와 fixture는 함께 사용하지 않는다.

## 1 입력 정규화와 검증

- Public 요청에서 data_mode, forecast_origin, snapshot, model_version은 받지 않는다. 미등록 키는 400이다. 모델 입력과 관계없는 임의 필드가 내부로 전달되지 않도록 DTO를 엄격히 정의한다.
- 문자열의 양끝 공백을 제거하고 CRLF는 LF로 바꾼다. 본문 내부 공백과 문맥은 보존한다. 프로그램명 1~100자, 설명 1~5000자. 중첩 객체가 선택값이면 생략 가능하지만 fee:null과 target_audience:null은 400이다. indoor_outdoor:null은 허용한다.
- confirmed_attributes 생략 시 [], target_audience.gender 생략 시 null, fee의 두 금액 생략 시 null, fee_basis 생략 시 UNKNOWN으로 정규화한다. days_of_week는 MON~SUN, age_groups는 옵션 순서, confirmed_attributes는 ID 오름차순으로 정렬한다. 배열 중복은 정규화로 숨기지 않고 400으로 거절한다. 다른 선택 객체는 임의로 생성하지 않는다.
- 필수값·타입·Enum·날짜/시간 형식·길이·음수 금액은 400 VALIDATION_ERROR. 시작일>종료일(INVALID_DATE_RANGE, field start_date), 시작시각>=종료시각(INVALID_TIME_RANGE, field operating_schedule.start_time), 기간 내 실제 운영요일 없음(NO_OPERATING_DAY), FREE에 양의 금액(FREE_WITH_AMOUNT, 0은 허용), UNDECIDED에 금액 지정(UNDECIDED_WITH_AMOUNT, 0 포함), PAID에 성인·아동 모두 명시적 0(PAID_ALL_ZERO)은 업무 오류다. 금액 코드 3개의 field는 fee. NO_OPERATING_DAY는 다른 업무 오류가 없을 때만 판정한다. P05는 200 valid=false+issues, P06은 422 INVALID_SCENARIO+details.issues. PAID 금액 미기재는 허용하고 PRICE_AMOUNT_UNKNOWN 경고. PARTIAL은 금액으로 전 프로그램 무료/유료를 확정하지 않는다.
- 동일 날짜 운영을 지원하며 자정 넘김은 미지원이다. 실제 운영일 = 기간 ∩ 운영 요일 − `operating_schedule.closed_dates`(기획자가 지정한 휴무일) − 검증된 시설 휴관일이다. 전체가 0일이면 NO_OPERATING_DAY. 미확인 시설 휴관은 경고로 남긴다.
- closed_dates는 선택값이며 생략하면 []로 정규화하고 오름차순 정렬한다. 형식 오류·중복은 400. 기간 밖 날짜는 업무 오류 CLOSED_DATE_OUT_OF_PERIOD(P05 200 valid=false, P06 422 INVALID_SCENARIO). 운영 요일이 아닌 날짜는 효과가 없으므로 경고 CLOSED_DATE_NOT_OPERATING_DAY로 알리고 정규화 결과에서 뺀다. 운영일이 0일이 된 주차는 결과에서 제외한다. 휴무일은 NEW_PROGRAM 특징(운영일수 등)에만 반영되며 Before 계산에는 영향이 없다. MOCK에서 closed_dates가 비어 있지 않으면 고정 조건이 바뀐 것이므로 UNSUPPORTED_MOCK_SCENARIO다.
- P05에서 로컬 업무 오류가 있으면 AI를 호출하지 않고 predictable=false, snapshot/model=null. valid는 차단 issues가 없다는 뜻이다. facility_supported는 B1 승인 지원 여부와 AI 지원 여부의 AND, predictable은 이 시설·기간·조건의 AI 판단이다. valid=true는 facility_supported=true 및 predictable=true를 요구한다. 빈 warnings/inputs/issues도 []로 반환한다.
- 시설 없음은 P05/P06 모두 404 FACILITY_NOT_FOUND. plan_id와 plan_version은 둘 다 있거나 둘 다 없어야 한다. 한쪽만 있으면 400. 없는 Plan은 404, 버전 충돌은 409. Plan 없이 속성을 보내거나 미등록 속성 ID를 보내면 P05/P06 모두 422 UNCONFIRMED_ATTRIBUTES.
- P03.supported는 시설 수준 승인 정보이고 P05.predictable은 날짜·모델 범위를 포함한 판정이다. 조회 목록 predictable=true는 B1 supported=true로 필터링할 뿐 특정 미래 기간의 예측을 보장하지 않는다. 소규모 승인 시설 목록이므로 MVP 페이지네이션은 제외한다. 100개 초과 시 별도 계약 개정 후 도입한다.
- MOCK는 FAC_DEMO_001 / EXHIBITION / 2026-11-16~29 / SAT,SUN / 14:00~20:00 조건에서만 고정 수치를 반환한다. 다른 predictive 조건은 P05 predictable=false+UNSUPPORTED_MOCK_SCENARIO, P06 422로 거절한다. STORED 필드만 바뀌면 같은 가상 수치를 쓰되 원본 scenario는 실제 입력으로 저장한다. 고정 SIM/Plan/Job ID는 fixture에서만 쓰고 서버는 요청마다 고유 ID를 발급한다.

## 2 Plan과 설명 속성

- P04/I01은 선택 기능이며 10/14 필수 E2E에서 제외한다. P04가 DRAFT Plan과 원문 세 필드 및 후보를 저장한다. plan_version=1이고 수정 API는 없다.
- DRAFT를 P05/P06에 사용할 때 program_name/event_type/description이 저장된 정규화 원문과 동일해야 한다. 달라지면 409 PLAN_CONTENT_CONFLICT. 설명을 고친 뒤에는 P04로 새 Plan을 받거나 plan_id/plan_version/confirmed_attributes를 빼고 직접 실행한다.
- P06은 DRAFT를 한 번 SEALED로 바꾸고 전체 Scenario를 확정한다. SEALED Plan으로 새 Idempotency-Key를 보내면 409 PLAN_ALREADY_USED. 동일 키의 재전송은 최초 응답을 재사용한다. P04 없이 실행하면 새 SEALED Plan을 만들고 version=1이다. 기존 Simulation의 입력이나 결과는 변경하지 않는다.
- confirmed_attributes의 ID는 Spring이 후보 소유관계와 원문 근거를 확인해 전체 객체로 해소한다. I02와 I03 모두 똑같은 해소 객체를 받는다. 내부 simulation_request는 plan_id/plan_version을 제외한 정규화 Scenario이며 그 안의 confirmed_attributes는 ID 배열이다. 최상위 confirmed_attributes는 Attribute 객체 배열이다. 두 배열의 ID 집합이 같아야 한다.
- 원문에 evidence_text가 없거나 source_field가 틀리면 502 AI_RESPONSE_INVALID. 후보는 항상 SUGGESTED이며 사용자의 선택은 실행 snapshot에 저장한다. MVP에서 설명 속성은 방문예측 특징에 자동 투입하지 않는다. 설명 기능 장애가 나면 사용자는 선택 경로를 건너뛸 수 있다.

## 3 Public 중복 실행 방지

- P06의 Idempotency-Key 헤더는 필수이다. 8~100자 영문·숫자·밑줄·하이픈. Frontend가 실행 의도 한 건에 UUID를 생성하고 접수 결과를 받을 때까지 보존한다. 시간 초과 때 동일 key와 동일 body로 다시 요청한다. 의도적 새 실행만 새 key를 사용한다.
- Spring은 정규화된 전체 Public body를 UTF-8 JSON으로 직렬화하고 SHA-256 해시를 저장한다. 객체 키는 재귀적으로 오름차순 정렬하며 구분자 앞뒤 공백은 제거하고 배열은 입력 정규화 순서를 따른다. Plan 메타정보도 포함한다. 동일 key+동일 해시는 최초 SimulationAccepted 응답을 그대로 202로 반환한다. 이미 완료/실패했어도 status_url로 현재 상태를 확인한다. 같은 key+다른 해시는 409 IDEMPOTENCY_CONFLICT.
- 이미 접수된 key 검사는 Plan 소비 여부·AI 재검증보다 먼저 한다. 새 요청은 로컬검증→I02→DB 트랜잭션에서 key 재확인→Plan/Simulation 저장 순서다. 동시 요청은 UNIQUE 제약으로 한 건만 접수한다. 충돌한 트랜잭션은 롤백한 뒤 저장된 해시와 응답을 조회한다. 접수 전 거절된 요청은 key를 소비하지 않는다.
- 로그인 없는 MVP는 공통 데모 접근 범위다. 동일 key는 전체 데모 서비스에서 유일하며 사용자별 사적 이력을 제공하지 않는다. 계정 도입 시 (owner_id,key)로 범위를 개정한다. MVP에는 삭제/키 TTL을 만들지 않고 Simulation 보존기간 동안 key를 함께 유지한다.

## 4 접수와 비동기 실행

- Backend1/2는 한 Spring 애플리케이션의 모듈로 구현한다. FacilityCatalogGateway는 모듈 인터페이스다.
- 모듈 담당(코드 충돌 방지): common(오류 응답·request_id·CORS·정규 JSON 해시), facility(P01~P03, 시설 테이블, Gateway), scenario(ScenarioInput DTO, 정규화·업무 검증기), ai-client(I01~I05·H01 클라이언트, 내부 DTO, AI 결과 검증기)는 Backend1. simulation(P04~P08, Idempotency, DB worker, 상태 전이, B2 테이블)과 app(실행 진입점), 배포 구성은 Backend2. 의존 방향은 simulation → B1 인터페이스뿐이다. B1 부품은 DB 상태·트랜잭션을 모르는 입력→출력 함수이고, 호출 시점과 실패 처리는 B2가 정한다. Flyway 파일은 `V{yyyyMMddHHmm}__{b1|b2}_{설명}.sql`이고 B1은 `db/migration/b1/`, B2는 `db/migration/b2/` 폴더로 소유를 구분하며 앱은 두 폴더를 함께 버전 순으로 적용한다. 버전은 중복될 수 없고 새 파일 버전은 main의 모든 마이그레이션보다 커야 하며, 머지 직전 main을 다시 받아 더 작으면 현재 시각으로 이름을 바꾼다. B2 테이블은 B1 테이블에 FK를 걸지 않는다. 공유 DB에 적용된 파일은 고치지 않고 새 파일을 추가한다. Frontend, Spring, FastAPI는 별도 프로세스다. 소스와 배포는 팀의 기존 저장소·Java 21 환경을 따른다.
- P06은 I02 재검증으로 model_version과 data_snapshot_id를 고정하고 forecast_origin을 서울 날짜로 생성한다. MOCK 통합시험에 한해 서버 설정 demo_forecast_origin=2026-10-14를 사용한다. REAL은 실제 접수일이다. 재전송에서는 최초 기준일을 유지한다. 학습 artifact와 snapshot은 불변 식별자로 관리한다.
- DB 단일 트랜잭션에 Plan 확정, Simulation QUEUED, request snapshot, 시설 표시정보 snapshot, 버전, 최초 202 응답, dispatch 대기정보를 저장한다. 커밋 후 202를 반환하고 Spring worker가 I03를 호출한다. 원격 AI 호출 동안 DB 트랜잭션을 열어두지 않는다. DB 저장 실패는 500 INTERNAL_ERROR이며 202를 반환하지 않는다.
- admission 단계 I02 장애는 502 AI_UNAVAILABLE/AI_RESPONSE_INVALID 또는 504 AI_TIMEOUT이고 Simulation을 만들지 않는다. 접수 후 I03 장애는 기존 Simulation에서 복구를 시도하며 P06의 접수를 번복하지 않는다.
- I03는 simulation_id와 정규화된 전체 내부 요청 해시를 멱등 기준으로 삼는다. 동일 요청은 동일 ai_job_id와 최초 202 응답을 반환한다. 다르면 409. 이 보장이 구현되고 시험된 후에만 Spring이 동일 simulation_id·동일 payload로 I03를 재전송할 수 있다. 새 simulation_id를 자동 발급하지 않는다.
- MVP는 별도 메시지 브로커 없이 simulation 테이블의 dispatch_state, next_attempt_at, attempts, lease_until과 version을 큐로 사용한다. 짧은 트랜잭션으로 작업을 claim하고 다른 worker와 중복 소유를 막는다. dispatch_state는 PENDING(ai_job_id 없음, I03 대기), POLLING(ai_job_id 있음, I04·I05 단계), DONE(terminal 상태와 동치) 세 값뿐이며 IN_PROGRESS 같은 점유 상태는 두지 않는다. 점유는 lease_until > now()와 version으로 판단한다. 재시도는 attempts·next_attempt_at으로 예약하고 상한은 deadline_at이다. PENDING에서 I03 재전송은 44행 조건(AI 멱등 구현·시험)을 충족한 뒤에만 한다. DONE 전환은 결과 저장 또는 오류 저장과 같은 트랜잭션에서 한다. lease 30초, worker tick 2초, HTTP connect timeout 2초/read timeout 5초를 로컬 시험 초기 설정으로 둔다. 로컬 Job deadline은 접수 후 180초. 재시도 간격 2/4/8초 후 최대 10초이며 deadline이 상한이다. P04만 read timeout 30초. 배포값은 실측 후 설정으로 변경하고 계약 의미는 유지한다.
- ai_job_id를 받으면 DB에 즉시 저장한다. Spring 재시작이나 lease 만료 시 ai_job_id 있는 비종료 작업(POLLING)은 I04부터 복구한다. ai_job_id 없는 작업(PENDING)은 I03을 아직 보내지 않았으면 같은 I03 요청부터, 이미 보냈으면 44행 조건을 충족한 뒤에만 같은 요청을 재전송한다. 결과 저장 재시도도 동일 ID를 사용한다. Frontend가 status를 조회하지 않아도 worker는 진행한다. I03 재전송 허용은 Spring 설정(기본값 false, 재전송 안 함)으로 두며, 44행 조건이 AI 멱등 시험 기록(같은 simulation_id·같은 본문 재전송, 다른 payload 409, 동시 전송, AI 재시작 후 재전송)으로 확인되고 409 코드(O-09)가 정해진 뒤에만 true로 바꾼다. false에서 I03 응답을 받지 못한 작업은 재전송하지 않고 deadline 후 FAILED+AI_TIMEOUT이다(1.3.1).
- AI는 ai_job 테이블을 소유하며 simulation_id UNIQUE, 요청 hash/snapshot/model/상태/result를 저장한다. FastAPI 재시작 시 ACCEPTED/QUEUED/RUNNING 작업을 같은 job_id로 복구한다. 계산 반복은 가능하지만 중복 Job은 생성하지 않는다. 모델/데이터가 사라졌으면 실패 사유를 저장한다. AI 테이블은 Spring이 직접 변경하지 않는다.

## 5 상태 전이와 실패

- I03 ACCEPTED와 AI QUEUED는 Public QUEUED다. AI RUNNING은 Public RUNNING. AI COMPLETED/FALLBACK 이후 Spring은 RUNNING+SAVE_RESULT+progress<=99로 유지한다. QUEUED는 current_step=null이고 steps는 모두 PENDING이다(I03 수락 뒤 QUEUED도 같다). AI RUNNING이 RUNNING 단계를 주지 않으면 Public은 current_step=PREDICT로 표시한다(DISPATCH COMPLETED / PREDICT RUNNING / SAVE_RESULT PENDING). AI가 RUNNING에서 단계를 항상 줘야 하는지는 AI 확인 사항이다. poll_after_ms는 QUEUED·RUNNING(P06 202 포함)에서 2000, terminal에서 0이다. 배포값은 설정으로 바꿀 수 있으나 202의 최소 500은 유지한다(1.3.1).
- I05 결과를 검증하고 simulation_result 저장과 Simulation의 COMPLETED/FALLBACK 전환을 한 DB 트랜잭션으로 커밋한다. 그 뒤 progress=100, error=null, poll_after_ms=0. Public 완료 상태가 보이면 P08은 즉시 200이어야 한다. DB 저장 실패 시 같은 결과를 다시 조회·저장하고 deadline 후 FAILED로 처리한다.
- QUEUED/RUNNING은 UNSUPPORTED/FAILED로 종료할 수 있다. 6개 상태 외 CANCELLED/SAVING 등 별도 상태는 추가하지 않는다. 단계는 DISPATCH/PREDICT/SAVE_RESULT이고 steps[].status는 PENDING/RUNNING/COMPLETED/FAILED/SKIPPED다. terminal에서는 current_step=null. 실패 진행률은 마지막 0~99 값을 보존한다. steps[]는 저장하지 않고 status·current_step·failed_step으로 계산한다: 진행 중은 current_step 앞 COMPLETED / current_step RUNNING / 뒤 PENDING, COMPLETED·FALLBACK은 전부 COMPLETED, FAILED는 failed_step 앞 COMPLETED / failed_step FAILED / 뒤 SKIPPED(examples 09·10·23). failed_step은 FAILED에서 필수이고 QUEUED·RUNNING·COMPLETED·FALLBACK에서는 null이다. AI I04가 UNSUPPORTED를 주면 worker는 polling을 멈추고 즉시 Public UNSUPPORTED로 종료한다(dispatch_state=DONE, 결과 행 없음, progress·ai_job_id 보존, 이후 I04·I05 호출 없음). 서버 deadline이 지난 뒤 받은 UNSUPPORTED는 FAILED+AI_TIMEOUT이다. 연결 실패·timeout·5xx는 UNSUPPORTED로 보지 않는다. UNSUPPORTED는 원인 error가 필수다. error.code는 AI I04가 준 원인 코드이고 UNSUPPORTED 원인 허용 목록(8장 표에서 의미에 "UNSUPPORTED 원인"이 있는 422 코드: UNSUPPORTED_FACILITY, OUT_OF_SUPPORTED_RANGE, UNSUPPORTED_MOCK_SCENARIO, UNSUPPORTED_TARGET_WEEK)에 있어야 한다. failed_step은 AI가 준 단계(I04 steps의 FAILED 단계), 없으면 PREDICT다(확정, 구현 완료 #16). steps는 failed_step이 있는 FAILED와 같은 방식으로 계산한다(구현 완료 #16). I04 UNSUPPORTED인데 원인 코드가 없거나 허용 목록 밖이면 Spring은 코드를 바꾸거나 만들지 않고(예: UNSUPPORTED_FACILITY로 대체 금지) Public FAILED+AI_RESPONSE_INVALID로 종료하며 P08은 500 SIMULATION_FAILED다. 이때 failed_step도 위와 같다(확정, 구현 완료 #16)(O-02, 1.3.1).
- terminal 상태는 덮어쓰지 않는다. 낙관적 version 확인으로 늦은 worker의 결과를 차단한다. FAILED 뒤 늦게 도착한 AI 완료 결과도 숫자 결과로 공개하지 않는다. 사용자의 명시적 새 실행은 새 key와 새 Plan을 사용한다.
- 화면 대기 60초는 UI 안내 시점이며 작업 실패 시점이 아니다. 사용자는 같은 simulation_id를 다시 조회한다. 접수 후 서버 deadline 180초 초과는 FAILED+AI_TIMEOUT. 일시적 status/result 통신 장애는 deadline 안에서 재시도한다. 재시작 후 AI_JOB_NOT_FOUND이면 FAILED; 임의 새 Job으로 대체하지 않는다.
- P08는 QUEUED/RUNNING=409, UNSUPPORTED=422, FAILED=500이며 공통 ApiError 바디를 반환한다. 접수 후 장애의 원인은 status.error.code에 보존한다. 완료 결과가 있는데 서버가 502/504를 임의 반환하는 상태 혼용을 막는다. UNSUPPORTED의 422 error.code는 status.error.code와 같다(UNSUPPORTED_FACILITY 같은 기본값 없음). FAILED의 500은 SIMULATION_FAILED이고 원인은 status.error.code에만 있다(O-05, 1.3.1). 1.3.1 이전에 error 없이 저장된 UNSUPPORTED 행은 조회 시 P07 FAILED + status.error.code AI_RESPONSE_INVALID(failed_step PREDICT), P08 500 SIMULATION_FAILED로 보인다. DB 행은 바꾸지 않고 조회 시 변환한다. UNSUPPORTED_FACILITY 등 다른 코드로 대체하지 않는다(O-05, 1.3.1).
- FALLBACK은 manifest에 등록된 검증된 대체 모델을 실제 실행할 때만 사용한다. 수치가 없으면 FALLBACK이 아니다. `model_version`은 접수 때 I02로 고정한 선택 모델, `executed_model_version`은 실제 실행 모델이다. COMPLETED는 둘이 같고 fallback_reason_code=null. FALLBACK은 둘이 다르고, executed_model_version은 접수 때 I02가 준 `fallback_model_versions`에 있어야 하며 fallback_reason_code가 필수다. Spring은 이 목록을 simulation.fallback_model_versions_jsonb(빈 목록은 [])에 저장해 결과 검증에 쓴다.

## 6 결과 범위와 검증

- Core 결과는 모든 선택 대상 주차의 with_program.estimate가 존재할 때만 COMPLETED/FALLBACK이다. 일부 주 예측이 없으면 전체 UNSUPPORTED, 원인 UNSUPPORTED_TARGET_WEEK. Before만 낼 수 없으면 Before와 모든 차이를 null+사유로 두고 After는 제공할 수 있다(6A).
- 프로그램 운영일이 있는 원천 Culture+ 주차만 선택한다. 입력 기간과 겹쳐도 운영일이 없는 주차는 결과에서 제외한다. 각 Week는 원천 주차의 start/end, 입력기간 교집합 overlap_start/end, 실제 program_operating_days를 함께 반환한다. REAL의 year/month/week_of_month는 공급자 규칙이다. MOCK의 월요일~일요일은 시험 설정이며 REAL 정의로 전용하지 않는다.
- period_summary는 선택 주차 전체의 예측값 합이다. 첫/끝 주차 전체가 포함되므로 행사 시작/종료일 밖의 유입도 포함할 수 있다. requested_start/end와 aggregated_start/end 및 week_count를 반환한다. UI는 “운영 주차 방문량 합계”로 표시한다. 운영일수/7로 안분하지 않고 해당 행사의 참가자수나 기간 고유인원으로 해석하지 않는다. 선택 주차 사이 빈 주차는 합계에 넣지 않는다.
- Before 주차 하나라도 null이면 baseline.period_total와 period_summary.baseline_total 및 기간 비교를 모두 null로 둔다. Before가 null인 주와 기간의 comparison은 absolute_change=null, percent_change=null, reason_code=BASELINE_UNAVAILABLE이다. 0이면 실제 0이고 absolute_change는 계산 가능하지만 percent_change=null+ZERO_BASELINE이다. 비율은 원래 수치로 계산하고 퍼센트만 소수 둘째자리 반올림한다. 예측 방문량은 음수가 아닌 실수이며 정수 반올림은 UI 표시만 한다.
- 주별 interval lower/upper는 둘 다 null이거나 둘 다 수치다. 수치면 0<=lower<=estimate<=upper. 미산출이면 interval_reason_code 필수. 기간 구간은 독립 보정이 있을 때만 제공하고 주간 끝값 단순합은 금지한다. MOCK 구간은 모두 null이다.
- B2는 AIJobResult의 ai_job_id/simulation_id/mode/forecast_origin, prediction의 snapshot/model/executed_model_version과 scenario_runs를 저장된 요청과 대조한다(6A 검증표). 검증 규칙 구현은 B1 AiResultValidator, 호출과 실패 처리는 B2. 주차·중복·운영일·순서, 합계/차이/비율, 구간, 비인과성, provenance를 확인한다. 합계 절대허용오차 0.01, 퍼센트 0.01%p. 불일치는 FAILED+AI_RESPONSE_INVALID이며 계산값을 조용히 고쳐 저장하지 않는다.
- REAL에는 MOCK provenance가 없어야 한다. MOCK의 입력 적용 APPLIED는 고정 예시 선택에 사용됐다는 뜻이며 실제 학습 반영이 아니다. 그 이유를 MOCK_FIXTURE_NOT_MODEL로 표시한다. APPLIED_FEATURES는 name/purpose/provenance로 용도를 구분한다. STORED 필드는 예측에 효과를 주지 않는다.
- 입력의 price/gender 등 때문에 forecast가 바뀌었다고 주장하려면 AI manifest와 검증 근거가 있어야 한다. validation.inputs는 사전 판단이고 최종 input_application은 실제 실행 모델 기준이다. 대체모델 사용 시 적용 목록이 달라질 수 있다.
- Audience/Dwell는 MVP에서 REFERENCE_STATS만 허용한다. 원천 검증 전에는 null. 미래 PREDICTED는 별도 버전에서 추가한다. share는 0~1이며 억제/미측정 범주는 null+reason이다. target_comparison은 선택한 연령대의 과거 비중 합이며 gender와의 교차 비중을 곱셈으로 만들지 않는다. 교차통계가 없으면 표시 범위를 설명하고 성별은 별도 참고값으로 표시한다. Dwell의 8개 구간 경계는 공급자 bucket_definition_id가 확인된 뒤 그대로 제공한다.
- Historical Analog는 행사별 event_id로 중복 제거하고 최대 3개. 당시 시설 전체 관측값이며 행사 참여인원 아님. data_quality.analog_count는 필터 후 전체 후보 행사 수로 표시 3건과 구분한다. MODEL provenance 관측값은 금지. source_cutoffs는 자료별 관측 종료일/실제 이용가능시각/스냅샷을 기록한다. MOCK 관측일은 null이며 2025를 실제 확보했다고 채우지 않는다.

## 6A Before/After 정의와 검증 (v1.3)

**용어.** After = `weekly_predictions[].with_program.estimate`(검증된 경우 lower/upper 포함). Before = `weekly_predictions[].baseline`(점추정, 구간 없음). 둘 다 시설 전체 Culture+ 주차 유입에 대한 모델 점추정이다. `target_definition.point_estimate_type`(MEAN/MEDIAN/MOCK_FIXED/UNSPECIFIED)은 manifest가 정한다. MEDIAN으로 검증되지 않았으면 화면에 "중앙값"이라고 쓰지 않고 "예측값(점추정)"으로 쓴다.

**정의.** Before는 After와 같은 실행 모델(`executed_model_version`), 같은 data_snapshot_id·forecast_origin·feature_set_version·대상 주차에서 특징 그룹 NEW_PROGRAM만 "신규 프로그램 없음" 값으로 바꿔 계산한, 모델상 가상 조건의 예측이다. `baseline.is_counterfactual=true`는 모델 입력상의 가상 조건이라는 뜻이며(`counterfactual_basis=MODEL_CONDITIONAL`), 검증된 인과적 반사실이 아니다. `comparison.comparison_type=MODEL_SCENARIO_DIFFERENCE`, `is_causal_effect=false`. 차이는 "같은 모델에서 프로그램 조건 유무에 따른 예측 차이"이며, 프로그램 개최로 생긴 순증 방문객 수라고 표시하지 않는다.

**특징 그룹(`applied_features[].feature_group`).** 실제 특징 이름과 목록은 AI manifest가 정하고, 각 특징을 아래 그룹 중 하나에 배정한다.

| 그룹 | 예시(후보, AI 확정 전) | Before에서 |
|---|---|---|
| NEW_PROGRAM | 신규 프로그램의 행사 유형, 대상 주차 운영일수·주말 운영일수·운영시간, 개막/종료/진행 주차, 동시행사 수에 더해지는 신규 1건, 검증되어 적용된 요금·실내외 상호작용 | 제외("프로그램 없음" 값) |
| FACILITY_PROFILE | 시설 ID·유형, 학습 구간 Historical Profile | 유지 |
| CALENDAR | 월·계절·주말·공휴일 | 유지 |
| HORIZON | 예측 거리, 데이터 경과일 | 유지 |
| KNOWN_CONCURRENT_EVENTS | forecast_origin 시점에 승인 매핑으로 알려진 기존 행사 | 유지 |
| MOCK_FIXTURE | MOCK 고정 응답 선택 | 해당 없음 |

**scenario_runs.** 결과에는 WITH_PROGRAM과 WITHOUT_PROGRAM 실행 기록이 정확히 하나씩 있다. B2는 응답 필드만으로 다음을 검증한다.

| 검증 | 규칙 | 불일치 처리 |
|---|---|---|
| 같은 모델 | 두 run의 model_version = executed_model_version | FAILED + AI_RESPONSE_INVALID |
| 같은 자료·기준일 | data_snapshot_id, forecast_origin이 저장된 요청과 같음 | 동일 |
| 같은 특징 버전 | feature_set_version이 두 run에서 같음 | 동일 |
| 같은 주차 | target_week_start_dates = weekly_predictions의 week.start_date 순서 | 동일 |
| 제외 범위 | WITH_PROGRAM은 [], WITHOUT_PROGRAM은 ["NEW_PROGRAM"] | 동일 |
| NOT_RUN | 모든 Before·차이 null, reason_code 필수, unavailable_metrics에 baseline 포함, 실행 정보 null | 동일 |
| REUSED_WITH_PROGRAM | NEW_PROGRAM 특징이 하나도 적용되지 않음. 모든 주 Before = After, 차이 0, reason PROGRAM_FEATURES_NOT_APPLIED | 동일 |

이 검증은 AI가 보고한 실행 기록이 형식상 일치하는지 확인하는 것이다. 실제 계산이 그대로 수행됐는지는 AI 측 테스트와 manifest 검토로 보장한다. B2는 수치를 계산하거나 고쳐 넣지 않는다.

**Before를 낼 수 있는 조건(REAL).** AI는 manifest에 아래 근거가 있을 때만 `validation_status=VALIDATED`로 Before 수치를 낸다. 하나라도 없으면 WITHOUT_PROGRAM run을 NOT_RUN으로 두고 Before=null + reason(BEFORE_NOT_VALIDATED, BEFORE_OUT_OF_SUPPORT, BEFORE_MODEL_UNAVAILABLE 등)을 반환한다.
- 학습 자료에 해당 시설(또는 검증된 시설군)의 "신규 행사 없음" 주차와 "신규 행사 있음" 주차가 모두 충분히 있다. 행사 정보 미확인 주는 "없음"으로 세지 않는다.
- 시간순 검증에서 실제로 행사가 없던 주의 관측값으로 NEW_PROGRAM 제외 예측의 오차를 평가했다.
- 요청 시설·주차·예측 거리가 그 검증 범위 안이다.

판정 기준값(표본 수, 오차 한도)은 AI/Data팀이 실데이터로 정하며 이 계약은 수치를 고정하지 않는다.

**입력이 모델에 반영되지 않은 경우.** REAL에서 실행 모델의 applied_features에 NEW_PROGRAM 특징이 하나도 없으면 두 조건의 모델 입력이 같다. 따라서 WITHOUT_PROGRAM은 REUSED_WITH_PROGRAM이고, Before = After, 차이 0이다. 비결정적 추론 모델이라도 두 번 실행해 생긴 무작위 차이를 Before 차이로 보고하지 않는다. MOCK 고정 응답에는 이 규칙을 적용하지 않는다(MOCK_FIXTURE 그룹).

**증감률 범위 표시.** After 구간이 있을 때 (lower−Before)/Before ~ (upper−Before)/Before를 화면 참고값으로 보여 줄 수 있다. 이 값은 Before의 불확실성을 반영하지 않으므로 "증감률 예측구간"이라고 부르지 않고 "After 구간을 Before 기준으로 환산한 참고 범위"로 표시한다. 별도 API 필드는 두지 않는다.

**MOCK.** baseline.provenance=MOCK, validation_status=NOT_EVALUATED, reason_code=MOCK_ONLY, point_estimate_type=MOCK_FIXED, validation_metrics=null. MOCK 수치는 모델 예측이나 검증 결과가 아니다. examples/25(Before 미제공)와 26(FALLBACK)은 처리 경로 시험용 MOCK 변형이며 limitations에 MOCK_TEST_VARIANT로 표시한다.

**AI/Data 확인 필요(미확정).** NEW_PROGRAM 특징 목록과 "없음" 값, 기존 동시행사 판정 규칙, Before 검증 기준값, point_estimate_type, fallback 모델 목록. 확정 전 REAL은 Before를 null로 둘 수 있다.

## 7 AI 연구 정책

- 현재 제공범위는 문서상 2025.01~12이며 실제 수령/검수 완료 여부는 AI/Data 확인 사항이다. 2026 추가분·전년 대비 성장률을 가정하지 않는다. REAL의 지원시설, target date/horizon, 원천 주차 및 결측 정책은 검증된 manifest로 관리한다. 값이 미확정이면 REAL predictable=false이다.
- Core Feature는 2025 시설 Historical Profile과 입력 기획조건·대상 달력 중 검증된 특징을 사용한다. 서비스에서 구할 수 없는 미래 직전 4주 방문량은 필수 특징으로 넣지 않는다. 과거 평가에서도 같은 입력 정책을 적용한다.
- 과거 검증 fold의 Historical Profile/Baseline/Analog/사전/전처리는 해당 학습 구간에서만 만든다. 2025 전체 평균을 먼저 만들고 2025 중간 시점을 평가하면 미래정보 누출이므로 금지한다. 실제 배포 artifact는 승인된 전체 학습범위로 재생성한다.
- 과거 다중행사 수를 학습했는데 미래 신규 행사 1개만 입력하는 차이를 감춘 채 전체 성능을 주장하지 않는다. 1차 서비스 지원은 행사 매칭/coverage가 충분하고 단일 주요 행사 입력정책과 대응되는 시설·주차로 제한한다. 다중행사 불확실 시설은 UNSUPPORTED하거나 별도 검증된 모델을 사용하며 한계를 반환한다. 행사 기록 누락은 행사 0으로 간주하지 않는다.
- 예측구간·Before 수치·품질등급·REAL horizon은 백엔드가 임의 확정하지 않는다. 미검증 구간은 null, 충분성은 UNKNOWN. 실제 주단위 정답이 없으면 월자료를 주자료로 변환하지 말고 새 API 버전에서 단위를 재설계한다.

## 8 저장 경계와 배포

- B1: facility_master, 승인 facility_event_map. B2: plan, simulation, simulation_result. AI: ai_job, 모델 manifest/artifact. AI/Data: 원천 snapshot, facility_week/event_day/event_aggregate. 양쪽 서버는 각 소유 테이블만 쓰고 필요한 영역만 읽는다.
- plan: plan_id PK, version, state DRAFT/SEALED, structure_input_jsonb, attributes_jsonb(NOT NULL, 기본 []), dictionary_version, scenario_jsonb, created_at/sealed_at. simulation: simulation_id PK, plan_id FK UNIQUE, idempotency_key UNIQUE, public_request_hash, normalized_request_jsonb, facility_snapshot_jsonb, accepted_response_jsonb, ai_request_jsonb, ai_job_id nullable UNIQUE, data_mode, forecast_origin, snapshot/model, fallback_model_versions_jsonb(NOT NULL, 기본 [], 배열), request_id(varchar(100) NOT NULL), status, progress, current_step, failed_step(nullable, DISPATCH/PREDICT/SAVE_RESULT), error_jsonb, created_at/updated_at/deadline_at, dispatch_state, attempts, next_attempt_at, lease_until, version. simulation_result: simulation_id PK/FK, public_result_jsonb, ai_result_jsonb, saved_at. ai_job: ai_job_id PK, simulation_id UNIQUE, request_hash, request_jsonb, status, result_jsonb/error_jsonb, lease/deadline/versions.
- plan 상태 규칙(B2 SQL CHECK): DRAFT는 P04에서만 만들고 structure_input_jsonb·dictionary_version이 필수이며 attributes_jsonb는 필수([] 가능), scenario_jsonb·sealed_at은 NULL이다. SEALED는 scenario_jsonb·sealed_at이 필수다. P04 없이 P06으로 바로 만든 Plan은 structure_input_jsonb·dictionary_version이 NULL이고 attributes_jsonb는 []다.
  - `ck_plan_draft_structure`: `state <> 'DRAFT' OR (structure_input_jsonb IS NOT NULL AND dictionary_version IS NOT NULL)`
  - `ck_plan_sealed`: `(state = 'SEALED' AND sealed_at IS NOT NULL AND scenario_jsonb IS NOT NULL) OR (state = 'DRAFT' AND sealed_at IS NULL AND scenario_jsonb IS NULL)`
  - `ck_plan_structure_pair`: `(structure_input_jsonb IS NULL) = (dictionary_version IS NULL)`
  - `ck_plan_no_structure_empty_attributes`: `structure_input_jsonb IS NOT NULL OR attributes_jsonb = '[]'::jsonb`
- simulation 상태 규칙(B2 SQL CHECK): `ck_simulation_failed_step`(값 3개), `ck_simulation_failed_step_required`(`status <> 'FAILED' OR failed_step IS NOT NULL`), `ck_simulation_failed_step_forbidden`(`status NOT IN ('QUEUED','RUNNING','COMPLETED','FALLBACK') OR failed_step IS NULL`), `ck_simulation_dispatch_state`(PENDING/POLLING/DONE), `ck_simulation_dispatch_done`(`(dispatch_state = 'DONE') = (status IN ('COMPLETED','FALLBACK','UNSUPPORTED','FAILED'))`), `ck_simulation_dispatch_pending_no_job`(`dispatch_state <> 'PENDING' OR ai_job_id IS NULL`), `ck_simulation_dispatch_polling_has_job`(`dispatch_state <> 'POLLING' OR ai_job_id IS NOT NULL`), `ck_simulation_fallback_versions_type`(`jsonb_typeof(fallback_model_versions_jsonb) = 'array'`). UNSUPPORTED의 failed_step은 아직 제한하지 않는다.
- result 재조회는 저장된 public_result_jsonb를 반환한다. 시설명 변경·최신 데이터·모델 변경·LLM 재호출로 과거 결과를 바꾸지 않는다. 별도 목록 API는 현재 MVP에 없다. Frontend는 실행된 simulation_id와 요청 key를 현재 브라우저 저장소에 보존한다. 공개 응답 JSON 객체의 키 순서는 의미가 없으며 Frontend·검사기는 키 순서에 의존하지 않는다. 값·배열 순서·숫자 표기는 보존한다. public_request_hash는 정규화 요청의 canonical JSON SHA-256을 소문자 hex 64자로 쓴다(DB CHECK는 두지 않는다). simulation_id는 `SIM_`, plan_id는 `PLN_`로 시작하는 서버 발급 불투명 문자열(1~100자)이며 클라이언트는 접두어 뒤를 해석하지 않는다(1.3.1).
- 공통 error.request_id는 실제 요청 추적 ID이며 null로 응답하지 않는다. AI 요청으로 전파하고 status 실패에도 보존한다. 예외 메시지·원문·secret을 그대로 공개하지 않는다. simulation.request_id는 최초 P06 요청의 request_id이며 worker의 I03~I05 호출과 저장되는 error.request_id(P07 status.error)에 이 값을 쓴다. P07 응답 헤더 X-Request-Id는 그 조회 요청 자신의 ID라 다를 수 있다. 요청 ID 헤더 이름은 `X-Request-Id`, 형식은 `^[A-Za-z0-9_-]{1,100}$`다(1.3.1). Public 요청에서는 선택이고 이 형식은 권장 형식이라 openapi Public 요청 헤더에는 pattern을 두지 않는다(Spring→AI 요청 헤더와 응답 헤더는 pattern 유지). 형식이 맞으면 서버가 그대로 쓰고, 없거나 형식이 틀리면 `REQ_`+32자 ID를 만든다(400으로 거절하지 않는다). 모든 Public 응답(오류 포함)은 이 헤더를 반환하고 오류 본문의 error.request_id와 같은 값이다. CORS는 이 헤더를 노출한다. Spring은 I01~I05 요청에 이 헤더를 반드시 보낸다(P04·P05·P06은 그 요청의 ID, worker 호출은 simulation.request_id). H01은 선택이다. AI가 이 값을 오류 본문 request_id와 응답 헤더로 돌려줄지는 AI 확인 사항이다.
- 프레임워크 기본 오류도 공통 ApiError로 반환한다: 정의되지 않은 경로 404 ROUTE_NOT_FOUND, 허용되지 않은 메서드 405 METHOD_NOT_ALLOWED(Allow 헤더 유지), 응답 형식 협상 실패 406 NOT_ACCEPTABLE, 지원하지 않는 요청 Content-Type 415 UNSUPPORTED_MEDIA_TYPE. request_id를 포함하고 message는 코드 이름이며 경로·메서드·헤더 원문을 노출하지 않는다. ROUTE_NOT_FOUND는 리소스가 없는 *_NOT_FOUND 코드와 구분한다.
- 로컬 Public 인증은 생략 가능. 외부 시연 배포는 공통 데모 접근키/리버스프록시 접근제한을 구성하고 공개 사용자 서비스를 주장하지 않는다. CORS는 승인 Frontend origin만. 내부 요청은 X-Internal-Api-Key를 요구하고 Docker 내부망에서만 노출한다. 5432/AI 포트는 외부 공개하지 않는다. 개인정보별 권한 시스템은 후속 범위다.
- 내부 API 4xx 처리는 **잠정 규칙(현재 B1·B2 구현 기준), AI 확인 대기이며 확정이 아니다**(O-09~O-11, 1.3.1). AI가 실제로 주는 HTTP 상태와 error.code를 확인하면 이 항목을 확정하거나 고친다. Spring은 AI 오류 본문의 error.code를 원래 코드로 보존해 판단·로그에 쓰고, Public에는 아래 코드만 쓴다. 4xx 본문이 ApiError가 아니면 AI_RESPONSE_INVALID다.
  - O-09 I03 409: 같은 simulation_id에 다른 payload로 보고 IDEMPOTENCY_CONFLICT. 재전송하지 않고 FAILED(failed_step DISPATCH). I03 422: error.code가 공개 422 코드면 그 코드, 아니면 AI_RESPONSE_INVALID.
  - O-10 I05 409 RESULT_NOT_READY: B1 클라이언트는 code=AI_UNAVAILABLE, aiCode=RESULT_NOT_READY, retryable=true로 전달한다. B2는 이를 일반 재시도(attempts 증가)가 아니라 polling으로 처리한다(aiCode RESULT_NOT_READY → 다음 폴링 예약, attempts 그대로). 횟수 제한 없이 deadline까지 기다리고, deadline이 지나면 FAILED+AI_TIMEOUT이다(5장 deadline 규칙과 같음). B2는 schedulePoll 경로로 처리하며, 이 동작은 B1·B2 공동 브랜치(#16)에서 테스트로 검증됐다(`SimulationWorkerResultIT.resultNotReadyPollsUntilDeadline`, 409 RESULT_NOT_READY 밖 코드는 `otherI05ConflictFails`). 이 경우 RESULT_NOT_READY는 Public에 내보내지 않는다(P08 409 RESULT_NOT_READY와 별개). I05 422: error.code와 관계없이 AI_RESPONSE_INVALID로 보고 FAILED(failed_step SAVE_RESULT). UNSUPPORTED는 I04만 판정한다(5장). B1 클라이언트는 code=AI_RESPONSE_INVALID, aiCode=AI가 준 원래 error.code로 전달하고, 원래 코드는 판단·로그용으로만 보존한다. I04·I05 404 AI_JOB_NOT_FOUND: B1 클라이언트는 code=AI_UNAVAILABLE, aiCode=AI_JOB_NOT_FOUND, retryable=false로 전달한다. retryable=false라 새 Job 없이 즉시 FAILED(55행)이고, P07 status.error.code=AI_UNAVAILABLE(B1 클라이언트 전달값 그대로 저장), P08=500 SIMULATION_FAILED다.
  - O-11 X-Internal-Api-Key 실패(401·403)와 그 밖의 4xx: 설정·요청 오류로 보고 AI_UNAVAILABLE, 재시도하지 않는다. 키는 환경변수 AI_INTERNAL_API_KEY로만 받는다.
- I04 UNSUPPORTED와 I05 422·409의 차이(5장·O-02·O-05·O-10 요약, 잠정 항목 포함):

| 경우 | 최종 status | 공개 error.code | failed_step | 재시도 | B1 클라이언트 전달값 |
|---|---|---|---|---|---|
| I04 200 UNSUPPORTED, 원인이 허용 목록 4개 안 | UNSUPPORTED(P08 422) | AI가 준 원인 코드(P08 422 error.code도 같음) | AI가 준 단계, 없으면 PREDICT(확정, 구현 완료 #16) | 없음. 즉시 종료, 이후 I04·I05 호출 없음 | 예외 아님. I04 JobStatus(status UNSUPPORTED, error) 그대로 |
| I04 200 UNSUPPORTED, 원인 없음·허용 목록 밖 | FAILED(P08 500 SIMULATION_FAILED) | AI_RESPONSE_INVALID | 위와 같음(확정, 구현 완료 #16) | 없음 | 예외 아님. I04 JobStatus 그대로(판정은 B2) |
| I05 422(O-10 잠정) | FAILED(P08 500 SIMULATION_FAILED) | AI_RESPONSE_INVALID | SAVE_RESULT | 없음 | code=AI_RESPONSE_INVALID, aiCode=AI 원래 error.code, retryable=false |
| I04·I05 404 AI_JOB_NOT_FOUND(O-10 잠정, AI 확인 대기) | FAILED(P08 500 SIMULATION_FAILED) | AI_UNAVAILABLE(B1 클라이언트 전달값 그대로) | I04: 현재 단계, 없으면 PREDICT / I05: SAVE_RESULT(B2 구현. I04는 `SimulationWorkerIT.jobNotFoundFails`로 검증, I05 테스트는 1.3.2 대기) | 없음. 새 Job 없이 즉시 FAILED | code=AI_UNAVAILABLE, aiCode=AI_JOB_NOT_FOUND, retryable=false |
| I05 409(O-10 잠정, AI 확인 대기) | 대기 중 RUNNING(SAVE_RESULT). deadline 뒤 FAILED(P08 500 SIMULATION_FAILED) | 대기 중 없음. deadline 뒤 AI_TIMEOUT | deadline 뒤 SAVE_RESULT(현재 단계) | 일반 재시도(attempts 증가) 아님. polling, 횟수 제한 없이 deadline까지(검증됨: `SimulationWorkerResultIT.resultNotReadyPollsUntilDeadline`, #16) | code=AI_UNAVAILABLE, aiCode=RESULT_NOT_READY, retryable=true |
| 1.3.1 이전 error null UNSUPPORTED 행(O-05 기존 행) | 조회 시 P07 FAILED(P08 500 SIMULATION_FAILED) | AI_RESPONSE_INVALID | PREDICT | 해당 없음(DB 행은 바꾸지 않고 조회 시 변환) | 해당 없음 |

### 공통 오류 코드

Public 응답의 error.code와 P07 status.error.code에 쓰는 코드다. 업무 코드는 ApiError가 아니라 P05 issues[]와 P06 422 INVALID_SCENARIO의 details.issues[]에 쓴다. 내부 코드는 AI 내부 API에서만 쓰고 Public으로 그대로 내보내지 않는다. UNSUPPORTED 원인 허용 목록은 의미에 "UNSUPPORTED 원인"이 있는 422 코드 4개다. INVALID_SCENARIO·UNCONFIRMED_ATTRIBUTES는 접수 전 검증 코드라 UNSUPPORTED 원인으로 쓰지 않는다(5장, 1.3.1).

| 코드 | HTTP | 의미 | 사용 API | 구분 |
|---|---|---|---|---|
| VALIDATION_ERROR | 400 | JSON·타입·Enum·필수값·형식·길이 오류, 미등록 키, 명시적 null, 필수 헤더 누락(field에 이름) | P02, P04~P06 | 공개 |
| FACILITY_NOT_FOUND | 404 | 시설 없음 | P03, P05, P06 | 공개 |
| PLAN_NOT_FOUND | 404 | 없는 Plan | P05, P06 | 공개 |
| SIMULATION_NOT_FOUND | 404 | 없는 Simulation | P07, P08 | 공개 |
| ROUTE_NOT_FOUND | 404 | 정의되지 않은 경로 | 전체 | 공개(1.3.1) |
| METHOD_NOT_ALLOWED | 405 | 경로는 있으나 메서드를 지원하지 않음. Allow 헤더 유지 | 전체 | 공개(1.3.1) |
| NOT_ACCEPTABLE | 406 | Accept가 application/json 계열을 허용하지 않음 | 전체 | 공개(1.3.1) |
| UNSUPPORTED_MEDIA_TYPE | 415 | 요청 본문 Content-Type이 application/json이 아님 | P04~P06 | 공개(1.3.1) |
| PLAN_VERSION_CONFLICT | 409 | plan_version이 저장된 Plan 버전과 다름 | P05, P06 | 공개 |
| PLAN_CONTENT_CONFLICT | 409 | DRAFT 원문과 요청의 program_name/event_type/description이 다름 | P05, P06 | 공개 |
| PLAN_ALREADY_USED | 409 | 이미 SEALED된 Plan을 새 Idempotency-Key로 사용 | P06 | 공개 |
| IDEMPOTENCY_CONFLICT | 409 | 같은 Idempotency-Key에 다른 요청 해시 | P06 | 공개 |
| RESULT_NOT_READY | 409 | QUEUED/RUNNING 상태에서 결과 요청 | P08 | 공개 |
| UNSUPPORTED_FACILITY | 422 | 시설은 있으나 예측 미지원(P05는 valid=false issue). UNSUPPORTED 원인 | P06, P07 status.error, P08 | 공개 |
| OUT_OF_SUPPORTED_RANGE | 422 | 날짜·horizon 등이 지원 범위 밖(통합설계서 5.1). UNSUPPORTED 원인 | P06, P07 status.error, P08 | 공개 |
| UNCONFIRMED_ATTRIBUTES | 422 | Plan 없이 속성을 보내거나 미등록 속성 ID | P05, P06 | 공개 |
| INVALID_SCENARIO | 422 | 업무 오류(details.issues[]) | P06 | 공개 |
| UNSUPPORTED_MOCK_SCENARIO | 422 | MOCK 고정 조건 밖(P05는 predictable=false). UNSUPPORTED 원인 | P06, P07 status.error, P08 | 공개 |
| UNSUPPORTED_TARGET_WEEK | 422 | 일부 대상 주차 예측 없음(61행). UNSUPPORTED 원인 | P07 status.error, P08 | 공개(1.3.1) |
| SIMULATION_FAILED | 500 | FAILED Simulation의 결과 요청. 원인은 P07 status.error.code | P08 | 공개 |
| INTERNAL_ERROR | 500 | DB 저장 실패 등 서버 내부 오류 | 전체 | 공개 |
| AI_UNAVAILABLE | 502 | AI 연결 실패·5xx, I04·I05 404 AI_JOB_NOT_FOUND(O-10 잠정) | P04~P06, P07 status.error | 공개 |
| AI_RESPONSE_INVALID | 502 | AI 응답이 스키마·계약과 다름, 결과 검증 실패, 원인 없거나 허용 목록 밖인 I04 UNSUPPORTED(5장), I05 422(O-10 잠정) | P04~P06, P07 status.error | 공개 |
| AI_TIMEOUT | 504 | AI 대기 초과, 접수 후 서버 deadline 초과 | P04~P06, P07 status.error | 공개 |
| INVALID_DATE_RANGE | — | 시작일 > 종료일 | P05 issues, P06 details.issues | 업무 |
| INVALID_TIME_RANGE | — | 시작 시각 >= 종료 시각(자정 넘김 미지원) | P05 issues, P06 details.issues | 업무 |
| FREE_WITH_AMOUNT | — | FREE인데 성인·아동 금액 중 0보다 큰 값 | P05 issues, P06 details.issues | 업무 |
| UNDECIDED_WITH_AMOUNT | — | UNDECIDED인데 금액 지정(0 포함) | P05 issues, P06 details.issues | 업무 |
| PAID_ALL_ZERO | — | PAID인데 성인·아동 금액이 모두 0 | P05 issues, P06 details.issues | 업무 |
| AI_JOB_NOT_FOUND | 404 | AI에 해당 Job 없음. Spring은 새 Job으로 대체하지 않고 즉시 FAILED. Public에는 P07 status.error.code AI_UNAVAILABLE, P08 500 SIMULATION_FAILED(위 잠정 규칙 O-10) | I04, I05 | 내부 |

그 밖의 업무·경고 코드(CLOSED_DATE_OUT_OF_PERIOD, NO_OPERATING_DAY, CLOSED_DATE_NOT_OPERATING_DAY, PRICE_AMOUNT_UNKNOWN 등)는 1장 본문을 따른다.

## 9 작업 순서와 완료 조건

10/12 계약 키·Enum 확정과 B1 인터페이스 5개(FacilityCatalogGateway, ScenarioValidator, CanonicalHasher, InternalAiClient, AiResultValidator)·stub 커밋 → B1 옵션/시설/부품, B2 Plan/접수/worker/상태·결과(stub 사용), AI I02~I05와 영속 Job 구현 → 10/13 동일 fixture로 각 서버·부품 점검 → 10/14 오전 stub 교체 → 10/14 P01~P03→P05→P06→P07→P08 실제 E2E. 이 날짜는 기존 통합 목표를 구체화한 권장 순서다.

추가 수용 테스트: 동일 Public key 재전송/다른 body 충돌, 동시 두 POST에서 한 Simulation, I03 응답 유실 후 같은 Job 복구, Spring/FastAPI 재시작 복구, result 저장 실패 때 아직 RUNNING, 완료 status 직후 result 200, Before/After 실행 기록 불일치 거절, Before 미제공 시 차이 null, FALLBACK 모델 버전 검증, 늦은 결과로 terminal 덮어쓰기 금지, 잘못된 snapshot/model/합계 거절, 주차 중간 시작 시 전체 주차 표시, 운영요일 없는 주 제외, 원문 수정 속성 거절, profile 미래정보 차단. 계약 파일 검사 통과와 실제 서버 시험 통과는 별도 기록한다.

공식 Schema 문법 참고: https://spec.openapis.org/oas/v3.0.3 . 이 URL은 OpenAPI 형식의 근거이며 프로젝트 정책 승인이나 모델 품질의 근거가 아니다.
