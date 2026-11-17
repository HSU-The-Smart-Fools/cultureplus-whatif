# Python v3.2 최종 산출물용 B안

2026-11-16. AI팀의 추가 개발을 전제로 하지 않는다. PR #19 head `71c4adf6365bcca9d3fec66f1c47189be74bf7e8`의 기존 POST /simulate만 호출한다. Python/Frontend/모델/데이터를 수정하지 않는다.

## 선택 정책

| 모드 | client / contract | 결과 |
|---|---|---|
| 기본 MOCK | fixture / legacy-1.3 | 기존 Public1.3 Fixture |
| 기존 REAL A안 | http / BAI-1.1.0 | 기존 I03/I04/I05 및 canonical Public1.4.0 |
| 선택 REAL B안 | python-sync / PYTHON-SIMULATE-1.0-COMPAT | 기존 Python 동기 호출 + **별도** 반올림 보고값 계약 |

B안은 `whatif.ai.sync-compatibility-reviewed=true`가 추가로 필요하다. 정상 P06은 즉시202이며 무거운 계산은 DB Worker가 수행한다. P07/P08 URL은 유지한다. B안의 결과 버전은 **1.4.0-python-sync-compat.1**이다. 기존 Public1.4.0 또는 기존 Frontend와 자동 호환되는 응답이 아니다. Frontend는 이번 작업에서 변경하거나 실행하지 않았다.

canonical 1.4의 정확한 주차/기간합 검증·schema는 그대로다. Java 내부에는 엄격한 숫자 계약의 매핑 시험 경로도 남아 있지만, 실제 v3.2를 위한 Spring 선택은 COMPAT만 허용한다. AI팀에 raw daily/BAI/영속 Job/추가 출력 개발을 요청할 필요가 없다.

## 호환 계약의 의미

등록된 별도 schema: `backend2/simulation/src/main/resources/contract/python-sync-compat-1.json`. 구현 Validator: PythonSyncPublicContract와 PythonSyncCompatibility. 기존 PublicResultContract는 이 버전만 명시적으로 추가 인식하며 알 수 없는 버전은 계속 차단한다.

루트는 contract_version/simulation_id/status/data_mode/forecast_origin/plan/target_definition/prediction/deployment_declaration의9필드다.

- target은 OFFICIAL_ATTENDANCE/PERSONS, point_estimate_type은 REPORTED_ROUNDED_TO_NEAREST_10이다. Culture+ 유입·순방문자·검증된 인과효과로 해석하지 않는다.
- `prediction.period_reported`에 AI가 반환한 Before/After/차이/비율을 그대로 둔다. `weekly_reported`에도 원래의 주차값·비율·운영일수·처음/마지막 운영일을 보존한다. 운영일 bounds를 전체7일 창 bounds로 위장하지 않는다.
- `consistency`의 주차 합과 비교 flag는 Backend 산술 진단이다. 원래 예측을 수정하지 않는다. 기간 After가340, 주차합이330이면 두 값을 모두 유지하고 불일치=false로 표시한다. 이 숫자는 설명용 합성값이다.
- 방문량은 현재 Python의10명 단위 값을 검사한다. 음수 Before/After, 비정상 숫자, 틀린 시설/일정/창·운영일수·모델버전은 거부한다. 감소·음의차이는 허용한다.
- 원시 일별 결과는 없으므로 `raw_daily_available=false`. 비율이null이면 `PYTHON_PERCENT_NOT_PROVIDED_OR_NONFINITE` 사유를 표시한다. 반올림된 Before0을 보고 실제 원시값0이라고 추정하지 않는다.
- 실제 AI 응답에 없는 executed model/snapshot/feature는null이고 execution_attestation은 NOT_PROVIDED_BY_PYTHON_API다. Backend의 승인 배포 Manifest 식별자는 `deployment_declaration`에 별도로 두고 execution_verified=false를 유지한다.
- forecast_origin은 Backend 접수 기준일이다. Python이 이를 feature cutoff로 사용했다고 주장하지 않고 BACKEND_ADMISSION_ONLY_NOT_MODEL_CUTOFF로 표시한다.
- 현재 Manifest는 일정별80% 구간을 승인하지 않는다. 이 경로도 prediction_interval=null 및 INTERVAL_NOT_VALIDATED_FOR_SCHEDULE을 반환한다. AI의 숫자 구간을 정식 검증 구간으로 승격하지 않는다.
- 시간·이름/설명·요금·목표층의 총량 미반영, 독립 반올림, 미검증 실행 metadata/모델 성능과 비인과 고지를 포함한다. REFERENCE_ESTIMATE/SCALE_BENCHMARK/UNSUPPORTED를 정상 Before/After로 바꾸지 않는다.

전달 필드는 Python이 실제 받는 facility/period/closed/program_name/description/fee/goal/interview뿐이다. 정확한 시설 매핑과 고정 날짜/요일 문법을 사용하고 plan의 해석 결과를 원본과 대조한다. interview=false이며 미지원 유형·추가 속성·복합 요금·지원하지 않는 목표층은 명시적으로 거부한다. 운영시간 원본은 plan에 보존하되 시간대 예측이라고 표현하지 않는다.

## REAL 배포 보호

RealAiManifest.load는 그대로다. approved/artifact hash/복합 ID/시설 capability/cutoff/as_of 조건을 우회하지 않는다. package MANIFEST.json을 승인 Manifest로 간주하지 않는다. COMPAT acknowledgement도 Manifest 승인을 대신하지 않는다.

Python이 인증키를 검사하지 않으므로 현 구현은 **전용 loopback endpoint만 허용**한다. 다른 호스트 URL은 HTTPS여도 B안에서 거부한다. 기존 AiClientSettings 검증 때문에 로컬 key 설정은 필요하지만 sync 클라이언트는 이를 인증 보장으로 취급하거나 Python에 전송하지 않는다. Gemini/OpenAI 키는 이 기능의 요구사항이 아니다.

현재 실제 배포를 자동 활성화하지 않았다. 기존 파일을 Backend 담당자가 읽기 전용 검토하여 승인 가능한 배포 Manifest를 준비해야 한다. 이를 증명하지 못하면 REAL 실행은 중단한다. 추가 Python 개발이 아니라 자료·배포 상태 확인 문제다. 외부 LLM 경로는 환경/네트워크에서 차단해야 하며 interview=false만으로 advisor.llm_report까지 차단되는 것은 아니다.

## 프로세스 한정 실행 설정

작업본 backend 폴더를 IntelliJ/Gradle로 연다. 기존 원본 저장소는 변경하지 않았다. 다음은 **준비된 전용 AI/시험 DB와 검토한 Manifest가 있을 때만** 사용할 값이며 이번에 실제 AI에 적용한 것이 아니다.

```ini
WHATIF_DATA_MODE=REAL
WHATIF_AI_CLIENT=python-sync
WHATIF_AI_CONTRACT=PYTHON-SIMULATE-1.0-COMPAT
WHATIF_PYTHON_SYNC_COMPAT_REVIEWED=true
WHATIF_AI_MANIFEST=(검토한 비공개 배포 Manifest의 절대 경로)
AI_BASE_URL=http://127.0.0.1:8000
AI_INTERNAL_API_KEY=(기존 설정 검증용 로컬 값; Python 인증이 아님)
AI_CONNECT_TIMEOUT=2s
AI_READ_TIMEOUT=75s
WHATIF_WORKER_ENABLED=true
WHATIF_WORKER_MAX_CONCURRENT_JOBS=1
WHATIF_PUBLIC_RESULT_V14_ENABLED=true
WHATIF_DEMO_FORECAST_ORIGIN=
DB_URL=(격리 DB JDBC URL)
DB_USER=(격리 DB 사용자)
DB_PASSWORD=(직접 비밀 주입)
```

Java21로 `gradlew.bat :app:bootRun` 또는 com.whatif.app.WhatIfApplication을 사용한다. .env 자동전달/영구 환경변수 변경은 하지 않는다. I03 resend=false는 그대로다. read75초는 제안 상한이지 실제 속도 보장이 아니며 남은 DB deadline을 기준으로 더 짧게 제한된다. Worker는 lease/3마다 heartbeat를 수행한다.

## 실행·복구

ai_job_id는null, 실행 중 dispatch_state는PENDING이다. `_sync` JSONB에 version/output_contract/NOT_SENT→SENT→RESULT_AVAILABLE 또는 UNCERTAIN/RESOLVED_FAILURE를 저장한다. SQL migration은 추가하지 않았다.

전역 advisory lock은 같은 DB의 모든 B endpoint를 직렬화한다. dedicated autocommit 세션1개를 점유하며 긴DB transaction/행잠금은 없다. 기존 ResultSaver의 INSERT+COMPLETED 트랜잭션을 재사용한다. heartbeat는 version을 증가시키므로 갱신과 완료 직렬화를 수행한다.

연결 실패/응답 유실/timeout은 재전송하지 않는다. SENT/UNCERTAIN이 남으면 새 B 작업도 전송하지 않고 실패시킨다. 다른 DB나 기존 /simulate 외부 호출까지 통제하지 못하므로 전용 서버·단일 작업 DB가 필요하다. remote exactly-once/취소 성공을 주장하지 않는다.

checkpoint가 저장되면 Worker/Backend 재시작 후 DB 저장만 재개한다. checkpoint 저장마저 실패하면 응답 복구는 불가능하며 실패·격리한다. 기본 운영 설정에는 자동 격리 해제/AI 재계산 기능을 넣지 않았다. 전용 AI의 잔여 계산이 없다는 운영 증거 없이 임의 SQL로 marker를 지우면 안 된다. 실제 운영용 감사 가능한 수동 복구 도구는 Backend 후속 과제다.

## 범위와 한계

기존 Public1.3/정식1.4/A안/Fixture는 보존했다. 새 계약을 이해하지 못하는 Frontend를 그대로 REAL B안에 연결하면 결과 화면 호환이 보장되지 않는다. 선택 설정은 이 변경을 검토했다는 명시적 확인이다. Backend/HTTP/DB 시험 성공과 실제 모델 정확도·Python 실측 성능은 별개다. 현재 자료의 실행 승인이 부족한 경우 AI팀 변경을 기다리는 대신 검토 전까지 미지원으로 유지한다.
