# 팀 통합 차단 사항과 완료 조건

2026-10-23 확인. 기준은 **origin/main `8a7e9ea`와 원격 브랜치**다. 원격의 `feature/b1-week2`(마지막 10/14), `feature/b1-skeleton`(10/13), `ai/chanho6699/mock-service`(10/09)는 모두 main보다 앞선 커밋이 0개다.
2026-10-24 재확인(origin/main `478a22b`): 위 세 브랜치 모두 여전히 main보다 앞선 커밋 0개, 새 원격 B1·AI 브랜치 없음. 1장 내용 변화 없음.
아래 "없음"은 **저장소(main·원격 브랜치)에서 확인되지 않았다**는 뜻이다. 팀원 로컬에 작업 중인 코드가 있는지는 알 수 없으므로, 각 담당자가 현황을 알려 주면 이 문서를 고친다.

## 1. 차단 사항

| # | 차단 사항 | 저장소 확인 내용 | 영향 | 담당 |
|---|---|---|---|---|
| X1 | `HttpInternalAiClient` 미구현 | `InternalAiClient` 구현체는 `FixtureInternalAiClient`(STUB, "10/14 오전 HttpInternalAiClient로 교체") 하나. 클래스 이름은 주석에만 있음 | Spring이 외부 AI를 호출할 수 없다. 실제 AI 연동 시험 전부 불가 | B1 |
| X2 | AI v1.3 내부 API 미구현 | `ai/api`는 stdlib `http.server` Mock. `GET /health`, `POST /internal/predict`(예전 v1 계약)만 있음. 5C-1에서 띄워 호출: `/internal/health`·`/internal/ai/v1/*` 5개 모두 404. Dockerfile·의존성 파일·모델·데이터 없음 | I01~I05·H01 호출 대상이 없다. I03 멱등·영속 Job 없음 | AI |
| X3 | Fixture MOCK 범위 판정 없음 | `FixtureInternalAiClient.validate`가 항상 `predictable=true` | 계약상 422/`predictable=false`여야 할 입력이 접수된다. B2 HTTP 시험 2건 SKIP | B1 |
| X4 | `AiResultValidator` 미완성 | `EnvelopeAiResultValidator` TODO(B1, 10/13): 주차·운영일·합계·변화율·구간·REAL 규칙 미이식 | 잘못된 AI 결과가 COMPLETED로 공개될 수 있다(ACCEPTANCE E14 계열 불가) | B1 |
| X5 | I01 후보가 항상 빈 배열 | Fixture `structure`가 `attributes: []` | P04 후보 선택 흐름을 실제 값으로 시험할 수 없다(B2 저장·조회는 동작) | B1(Fixture), AI(실제 I01) |
| X6 | Frontend 코드 없음 | `frontend/`에 `.gitkeep`만 있음 | 화면 E2E(E15·E22·E27) 불가. CORS를 실제 origin으로 시험하지 못함 | Frontend |
| X7 | v1·v1.3 계약 문서 혼재 | 루트 `contracts/AI_API.md`, `docs/API_SPEC.md`, `docs/MOCK_API.md`는 v1(`/internal/predict`). `backend/docs/contract/`는 v1.3 | AI·Frontend가 예전 계약으로 구현할 위험(X2의 원인 중 하나로 보임) | 계약 담당 |
| X8 | CONTRACT 1.3.1 미확정 | `CONTRACT_OPEN_ITEMS.md` O-01~O-13 | 잠정 규칙으로 통합하면 나중에 화면·worker 동작이 바뀔 수 있다 | 계약 담당 + 각 항목 주체 |
| X9 | 시설 데이터 STUB | `InMemoryFacilityCatalog`(FAC_DEMO_001만, "4주차 JPA로 교체") | REAL 시설 시험 불가. MOCK 통합에는 지장 없음 | B1 |

## 1-1. B2 쪽 해결 사항 (Phase 5D, 2026-10-24)

아래는 B2 안에서 끝난 일이라 통합을 막지 않는다. 상세는 [PHASE5D_HARDENING.md](PHASE5D_HARDENING.md).

| 이전 문제 | 해결 | 남은 의존 |
|---|---|---|
| I04 `UNSUPPORTED`를 받아도 polling만 계속해 deadline 뒤 `FAILED AI_TIMEOUT` | 즉시 Public `UNSUPPORTED` 종료(원인 422 코드·AI 실패 단계 보존, 결과 없음, polling 중단) | 정책·코드는 [5D 잠정](CONTRACT_OPEN_ITEMS.md) O-02·O-05·O-06. 실제 AI 응답으로는 미검증(X1·X2) |
| 앱 시계가 DB보다 느리면 DB 기준 deadline 후에도 I03 전송 | I03 직전 lease 갱신에 DB 시계 deadline 조건 | 없음 |
| 인스턴스 간 시계 차이로 `updated_at < created_at` CHECK 위반 → 상태 갱신·deadline 종료 반복 실패 | `updated_at`이 뒤로 가지 않게 저장 | 없음. `created_at`·`deadline_at`은 여전히 접수 앱 시계로 정해짐(판정은 DB 시계) |

B2가 B1·AI·Frontend 결과 없이 더 고칠 것은 없다. 아래 1장 X1~X9는 그대로 남아 있다.

## 2. 담당자별 통합 완료 조건

| 담당 | 완료 조건 | 확인 방법 | 막고 있는 것 |
|---|---|---|---|
| **B1** | `HttpInternalAiClient`: I01~I05·H01 HTTP 호출, connect 2초/read 5초(P04 30초), `X-Internal-Api-Key`·`X-Request-Id` 전송, 연결 실패·5xx→`AI_UNAVAILABLE`, 스키마 불일치→`AI_RESPONSE_INVALID`, timeout→`AI_TIMEOUT`, I03 409→`IDEMPOTENCY_CONFLICT`, 없는 Job→aiCode `AI_JOB_NOT_FOUND`, I04/I05만 `retryable`, **I03 자동 재시도 없음**, **I04 `UNSUPPORTED`는 예외가 아니라 `JobStatus` 응답으로 반환**(B2가 그 응답으로만 UNSUPPORTED 종료) | B1 단위 시험(계약 예시 12~18·26으로 직렬화·역직렬화) + `AI_ACCEPTANCE_TESTS.md` B 단계 | X1 |
| B1 | Fixture·I02 결과에서 MOCK 범위 판정(examples/06 조건 외 → `predictable=false`+`UNSUPPORTED_MOCK_SCENARIO`, `closed_dates` 비어 있지 않음 포함) | B2 `SimulationAdmissionHttpIT`·`SimulationValidationHttpIT`의 SKIP 2건이 PASS | X3 |
| B1 | `AiResultValidator` 규칙(check_contract.py 나머지) | fixture 11/17/25/26 통과, 부정 사례 거절 단위 시험 | X4 |
| B1 | 실제 AI 사용 설정 연결. B1 `facility.yml`에 `whatif.ai.base-url`(`AI_BASE_URL`), `whatif.ai.internal-api-key`(`AI_INTERNAL_API_KEY`), timeout, `whatif.ai.client: fixture\|http` 키는 이미 있으나 `B1Beans`가 아직 읽지 않고 항상 Fixture를 쓴다 | `whatif.ai.client=http`로 HTTP 클라이언트가 선택되고, B2가 compose에 넣을 값 목록 확정 | X1, B2 S6 |
| **AI** | v1.3 서버: H01, I01~I05를 OpenAPI v1.3대로(JSON 키·Enum·required·additionalProperties false) | A 단계 시험 + 스키마 검사 | X2 |
| AI | 영속 `ai_job`(simulation_id UNIQUE, request_hash), I03 멱등(같은 요청→같은 ai_job_id·최초 202, 다른 payload→409), 재시작 후 같은 Job 복구 | AT-I03-1~9 기록 | X2, O-07 |
| AI | Docker 이미지·실행 문서(포트, 환경변수, health) | `docker run` 후 H01 READY | X2 |
| AI | I04/I05 오류 코드(`AI_JOB_NOT_FOUND`, 409/422 코드), UNSUPPORTED를 내는 조건. I04 `UNSUPPORTED`는 최종 판정일 때만, `error.code`는 422 계열 공개 코드, 해당 단계는 `steps`에 FAILED | `AI_ACCEPTANCE_TESTS.md` AT-I04-5, AT-B-10~12. O-06·O-09·O-10 결정에 참여 | O-06, O-09, O-10 |
| **Frontend** | P01~P08 호출, Idempotency-Key 생성·보관·재사용, `poll_after_ms` polling, P08 결과 화면, MOCK 배너, 오류 코드별 처리, 새로고침 복원 | `FRONTEND_INTEGRATION.md` 기준 화면 시험, ACCEPTANCE E15·E22·E27 | X6 |
| Frontend | 개발·시연 origin 확정 | B2가 `WHATIF_CORS_ALLOWED_ORIGINS` 설정 후 preflight·본 요청 확인 | X6 |
| **계약 담당** | 루트 v1 문서에 "v1.3으로 대체됨, 기준: backend/docs/contract" 표시(또는 정리) | 저장소에서 v1 경로만 안내하는 문서가 없음 | X7 |
| 계약 담당 | CONTRACT 1.3.1: O-01~O-13 결정 | 결정 문서 + B2·B1 테스트의 `[미확정]` 표시 제거 | X8 |
| **B2** | (S1~S4 충족 후) compose에 AI 서비스 추가(내부망만, 포트 비공개), Spring AI 설정 연결, 실제 AI 대상 E2E 실행·기록 | `AI_ACCEPTANCE_TESTS.md` B 단계 | X1, X2 |
| B2 | 1.3.1 결정 반영(`StepsCalculator`, `PollAfterPolicy`, `AiStatusMapper`(5D 잠정 UNSUPPORTED 정책 포함), `SimulationResultQueryService`, `i03-resend-allowed`) | 해당 단위·HTTP 시험 확정값으로 변경 | X8 |
| B2 | CORS 실제 origin 시험 | Frontend origin으로 preflight 200·본 요청 `X-Request-Id` 노출 확인 | X6 |

## 3. 실제 AI 통합을 시작하기 위한 최소 조건

1. AI v1.3 서버가 컨테이너로 떠서 H01 READY, I02~I05가 `examples/12~17`과 같은 구조로 응답(I01은 선택 기능이라 나중에 가능).
2. B1 `HttpInternalAiClient`가 main에 들어오고, 설정으로 Fixture와 HTTP 클라이언트를 고를 수 있음.
3. B1 MOCK 범위 판정 완료(SKIP 2건 해소). `AiResultValidator`는 최소한 합계·주차·모델/snapshot 대조 규칙.
4. AI 주소·내부 키 환경변수(B1 `facility.yml`의 `AI_BASE_URL`·`AI_INTERNAL_API_KEY`, 기본 주소 `http://localhost:8000`)를 AI 서버의 실제 포트·키 방식과 맞춤. 값은 임의로 정하지 않는다.
5. `i03-resend-allowed=false` 그대로 시작(멱등 시험 전에는 바꾸지 않는다).

이 다섯 가지가 되면 B2가 compose에 AI를 넣고 `AI_ACCEPTANCE_TESTS.md` B 단계를 실행한다. 1.3.1 미확정 사항은 통합을 막지 않지만, 결정 전 화면은 `status` 기준으로만 분기해야 한다.
