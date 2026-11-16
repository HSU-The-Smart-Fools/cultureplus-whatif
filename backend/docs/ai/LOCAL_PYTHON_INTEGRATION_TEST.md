# 실제 Python v3.2 로컬 기술 통합 시험

이 경로는 모델·데이터의 REAL 배포 승인, as-of 누출 배제 또는 예측 정확도 승인이 아니다. 기존 RealAiManifest.load, 기본 MOCK/Fixture, 정식 Public1.4, BAI A안은 변경하지 않았다.

## 실행 경계

실행 클래스 `localintegration.LocalPythonIntegrationApplication`은 app의 **src/test/java**에만 존재하며 일반 WhatIfApplication의 com.whatif 스캔 범위 밖이다. production bootJar에는 포함되지 않는다. 일반 실행기의 AI client 설정에 시험 모드를 추가하지 않았다. 일반 JAR에서 설정만 바꿔 이 경로를 활성화할 수 없다.

시험 클래스는 별도의 Spring 구성에서 production B1Beans와 WhatIfApplication만 제외하고 실제 Controller/Service/JDBC/Worker를 사용한다. 독립 시험용 시설 Catalog와 기존 PythonSimulateClient의 위임 어댑터를 제공한다. 시설·기간은 이미 실행한 북서울미술관/2026-11-23~12-06 한 시험 사례만 허용한다. 이것을 일반 지원 시설·예측 유효 범위 승인으로 사용하지 않는다.

실행 시 다음 조건을 모두 검사한다.

- JVM `-Dwhatif.local-ai-test=true`와 `LOCAL_AI_INTEGRATION_ACK=UNVERIFIED_LOCAL_ONLY` 동시 지정.
- Docker 내부, 네트워크 인터페이스 lo만 존재, IPv4 route 없음.
- AI 주소 127.0.0.1:8000, API/관리 서버 주소 127.0.0.1, JDBC 주소 127.0.0.1:5432로 고정.
- DB 이름 `cp_b_real_test_<12자리hex>`, 임의 자격증명, 64자리 임의 식별 표식 필요. Flyway 전 별도 schema의 표식을 확인한다. 일반 개발 DB whatif를 선택할 설정은 없다.
- profile/config/JVM 옵션의 환경변수 덮어쓰기 차단. 프로필은 local-ai-integration-test로 고정.
- 키 사용 금지, 검증한 inventory의 56파일 hash와 모델 hash 일치 확인.

시험 runner는 Python·Java·새 PostgreSQL을 Docker network-none namespace의 loopback에 둔다. 호스트 포트를 publish하지 않고 AI src/model/data를 읽기 전용으로 마운트한다. AI env 파일 자동 로드를 막고 interview=false, LLM URL 비움으로 실행한다. 패키지는 자료 연결 전 준비한 격리 venv 이미지를 재사용한다.

내부 DataMode/DB 열은 기존 두 값 구조와 production Worker의 수치 경로 재사용을 위해 REAL로 저장된다. 이것은 승인 상태가 아니다. P08은 반드시 아래 시험 봉투로 구분한다. worker는 시험 runner에서 production SimulationWorker.runOnce를 명시적으로 호출한다. 일반 개발 환경의 Worker 자동 실행 기본값은 바꾸지 않는다.

## 저장·조회 계약

새 최상위 버전은 **1.4.0-python-sync-compat.local-test.1**이다. 기존 **1.4.0-python-sync-compat.1** 결과를 compatibility_result에 그대로 담는다. 기존 호환 버전이나 정식 Public1.4의 필드/검증은 변경하지 않았다.

```json
{
  "contract_version": "1.4.0-python-sync-compat.local-test.1",
  "execution_scope": "LOCAL_INTEGRATION_TEST_ONLY",
  "verification": {
    "manifest_approved": false,
    "as_of_verified": null,
    "model_accuracy_verified": false,
    "production_approved": false
  },
  "compatibility_result": "기존 호환 결과 객체 전체; 실제 JSON에서는 문자열이 아님"
}
```

최상위 필드는 위 4개로 한정한다. verification의 누락/추가/true 선언, as_of_verified의 null 이외 값, 임의 scope/version을 거부한다. 내부 결과는 기존 PythonSyncPublicContract로 계속 엄격히 검증한다. 위 JSON은 모양 설명이며 유효한 수치 예제 응답은 아니다.

_sync.output_contract에도 시험 버전을 저장한다. 다른 client/contract로 재실행하면 기존 Worker의 계약 일치 보호가 작동한다. prediction transport_contract와 내부 결과 버전은 원래 호환 버전이다. 원래 반올림 값·합계 불일치·null 구간·실행 metadata 미제공 고지를 유지한다.

LocalPythonTestResult가 봉투를 생성/검증한다. PublicResultContract는 알려진 시험 버전을 명시적으로 인식한다. SimulationResultQueryService는 검증 후 내부 결과의 simulation_id/status/data_mode와 DB 행을 대조하므로 기존 소유 결과 확인을 생략하지 않는다. 결과 INSERT+COMPLETED의 기존 트랜잭션은 그대로 사용한다.

deployment_declaration의 식별자는 이번 로컬 모델 파일/전체 inventory의 SHA-256에 기반한다. 내부 기존 schema의 official_/snapshot_ 형식을 재사용하지만 정식 RealAiManifest의 합성 identity/승인을 충족했다고 주장하지 않는다. 따라서 외부 봉투의 미승인 선언을 제거해서 배포 결과로 재사용하면 안 된다. 예측 API가 실행한 artifact를 직접 attest한다는 뜻도 아니다.

## 시험 방법과 제한

시험 classpath를 구성할 때 **test.runtimeClasspath의 buildDependencies까지 빌드**해야 한다. testClasses만 실행하면 dependency JAR가 이전 버전일 수 있다. API 폴링에는 HttpClient 하나를 재사용한다. 시험 중 오류가 나도 SENT/UNCERTAIN을 지우거나 자동 재계산하지 않는다.

P06 접수·중복/충돌, DB QUEUED 관측, 비동기 runOnce, RUNNING HTTP/DB 관측, heartbeat/version 및 stale version 거부, COMPLETED, P08 JSON=DB, 반복 조회를 시험한다. 원본 응답과 P08은 비공개 작업 디렉터리에만 보관한다. 시험 후 앱을 닫고 해당 임시 컨테이너만 정리한다. 기존 DB/볼륨에 접속하거나 초기화하지 않는다.

이 경로는 CLI/HTTP/DB 기술 시험용이다. 기존 Frontend는 새 봉투를 처리하도록 수정되지 않았으며 운영 배포·일반 시연 서버 활성화 경로로 제공하지 않는다. 웹 시연은 별도 Frontend 계약 대응과 검토가 필요하다. 실제 모델 정확도, 일정별 80% coverage, 원시 일별 결과, 완전한 as-of provenance는 이 시험으로 검증되지 않는다.
