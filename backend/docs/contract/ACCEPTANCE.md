# 실제 서버 수용 테스트

기록할 값: 날짜, Spring/AI commit, contract version, data_mode, simulation_id, 담당자, 로그 위치. 성공/실패/미실행을 구분한다. 아래 상태는 모두 NOT_RUN이다. E26은 AI팀, E27은 Frontend가 기록한다.

| ID | 동작 | 기대 결과 |
|---|---|---|
| E01 | P01~P03 조회 | FAC_DEMO_001과 Enum/지원정보 일치 |
| E02 | examples/06으로 P05 | valid/facility_supported/predictable=true, 고정 snapshot/model |
| E03 | 같은 입력 P06 및 UUID header | 202 및 고유 Simulation/Plan, DB 저장됨 |
| E04 | 완료 전 P08 | 409 RESULT_NOT_READY |
| E05 | P07 종료 후 P08 | COMPLETED progress=100 직후 200, Before 17200 → After 19900, +2700, +15.70%, comparison_type=MODEL_SCENARIO_DIFFERENCE |
| E06 | 같은 key/body 재전송 | 최초 202 동일 Simulation. Plan/Job 추가 없음 |
| E07 | 같은 key에 다른 body | 409 IDEMPOTENCY_CONFLICT |
| E08 | 같은 key로 동시 POST 두 건 | 두 응답 같은 ID, 한 Plan/Simulation만 생성 |
| E09 | I03 응답 유실 후 동일 payload 재전송 | 같은 ai_job_id, 작업 중복 생성 없음 |
| E10 | Spring 재시작 | ai_job_id 있으면 I04부터, 없으면 동일 I03 재전송 |
| E11 | FastAPI 재시작 | 영속 ai_job의 동일 ID로 복구 또는 실패 사유 저장 |
| E12 | 결과 DB 저장 실패 주입 | 완료 상태 공개 안 됨. 저장 성공 후에만 progress=100 |
| E13 | 서버 deadline 후 늦은 결과 | FAILED 유지, 수치 반환 없음 |
| E14 | 다른 snapshot/model/mode/합계 응답 | FAILED AI_RESPONSE_INVALID, 수치 수정으로 은폐 안 함 |
| E14a | WITHOUT_PROGRAM run의 model/snapshot/forecast_origin/주차가 WITH_PROGRAM과 다름 | FAILED AI_RESPONSE_INVALID |
| E14b | Before 미제공 응답(examples/25 형태) | 200, Before·차이 모두 null+BASELINE_UNAVAILABLE, 화면에 0% 표시 안 함 |
| E14c | FALLBACK 응답(examples/26 형태) | executed_model_version이 접수 시 저장한 fallback 목록에 있으면 FALLBACK 공개, 없으면 FAILED |
| E14d | REAL에서 NEW_PROGRAM 특징 미적용 | Before=After, 차이 0, PROGRAM_FEATURES_NOT_APPLIED |
| E15 | UI 60초 경과 | “실행 중” 안내. 강제 재실행 안 함. 같은 ID 재조회 |
| E16 | 날짜 역전·FREE 양의 금액·운영일 없음 | P05 200 valid=false, P06 422 INVALID_SCENARIO |
| E17 | 없는 시설/Simulation | 404 정확한 오류 코드, request_id 비어 있지 않음 |
| E18 | P04 원문 변경 및 옛 속성 재사용 | 409 PLAN_CONTENT_CONFLICT, 새 후보 확인 안내 |
| E19 | Plan 없이 속성·잘못된 속성 | 422 UNCONFIRMED_ATTRIBUTES |
| E20 | 완료 후 시설 마스터/모델 변경 및 재조회 | 저장된 결과와 시설 snapshot 동일 |
| E21 | 다른 MOCK predictive 조건 | P05 predictable=false, P06 422 UNSUPPORTED_MOCK_SCENARIO |
| E22 | 모든 null 보조지표 표시 | 0%로 표시하지 않음, 이유 표시 |
| E23 | 모델 테스트에서 주차 중간 시작·종료 | 전체 원천 주차 합계와 요청기간을 별도 표시. 안분 금지 |
| E24 | 모델 테스트에서 운영일 없는 주차 | 해당 주차 제외, week_count 및 합계 일치 |
| E25 | 검증 fold의 Historical Profile | 평가 대상 정답 포함한 2025 전체 프로필을 사용하지 않음 |
| E26 | AI 모델 시험: NEW_PROGRAM만 바꾼 두 입력 | 다른 특징 그룹 값이 두 실행에서 동일함을 AI 테스트 로그로 확인 |
| E28 | 휴무일 지정(examples/27 형태, REAL 또는 전용 시험 응답) | 지정일이 program_operating_days에서 빠짐, 기간 밖 날짜는 P05 valid=false·P06 422, 운영일 0 주차 제외 |
| E27 | 화면 문구 | “중앙값”·“순증 방문객”·“증감률 예측구간” 표현 없음. 차이는 “프로그램 조건 유무에 따른 예측 차이” |

E14a~E14d와 E23/E24는 실제 REAL 지원 manifest 또는 해당 조건 전용 시험용 AI 응답으로 시험한다. 기본 공통 MOCK fixture를 임의 다른 예측조건에 그대로 사용하지 않는다. 시험용 응답도 MOCK임을 명시하고 별도 fixture로 관리한다.
