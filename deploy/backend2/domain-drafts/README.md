# Backend2 도메인 상태 전이 초안 (v1.3)

> **초안이다.** Backend1의 Gradle 멀티모듈 골격(`settings.gradle`, `simulation` 모듈)이 아직 없어
> Java 21 표준 라이브러리만으로 컴파일·테스트할 수 있는 독립 작업 영역에 두었다.
> 골격이 들어오면 `simulation` 모듈로 옮기고 JUnit 5로 테스트를 전환한다.

기준: 통합설계서 v1.3 부록 D 2·5, 계약 패키지 v1.3 `CONTRACT.md` 2·5장, `openapi_v1.3.yaml`
(`SimulationStatus.status`, `Step.code`, `current_step`). 구버전 Persona/A·B·C 코드는 사용하지 않았다.

## 범위

포함: Plan / Simulation의 상태 Enum과 상태 전이·값 조합 검증.

제외: Spring Boot, JPA, Flyway, DB 저장, Public API·DTO, Worker, AI 호출, 원문 일치 검사(PLAN_CONTENT_CONFLICT),
HTTP 오류 코드 매핑, `steps[]` 배열 관리(C2 임시안), 결과·FALLBACK 모델 검증.

**이 코드는 원자성과 동시성을 보장하지 않는다.** 결과 저장과 COMPLETED 전환의 원자성, 늦은 worker 차단(낙관적 version),
같은 Plan·Idempotency-Key 동시 소비는 DB 트랜잭션·UNIQUE·조건부 UPDATE가 보장해야 한다(`../db-drafts` 참조).

## 구조

```
src/main/java/cultureplus/simulation/domain/
  IllegalStateTransitionException.java   허용되지 않은 전이
  plan/PlanState.java                    DRAFT, SEALED
  plan/Plan.java                         Plan 상태 전이 (불변 객체)
  simulation/SimulationStatus.java       6개 공개 상태, isTerminal(), hasResult()
  simulation/SimulationStep.java         DISPATCH, PREDICT, SAVE_RESULT
  simulation/SimulationState.java        status + progress + currentStep + errorCode 전이 (불변 record)
src/test/java/cultureplus/simulation/domain/
  testing/MiniTest.java                  JUnit 대체 임시 테스트 도구
  plan/PlanTest.java                     Plan 10건
  simulation/SimulationStateTest.java    SimulationState 28건
  DomainTestMain.java                    진입점 (실패 시 종료 코드 1)
run-tests.ps1                            컴파일 + 테스트 실행
```

패키지 `cultureplus.simulation.domain`은 임시 이름이다. B1이 정하는 기본 패키지로 옮긴다.

## 실행

필요: JDK 21 (`javac`/`java`가 PATH에 있거나 `JAVA_HOME` 설정). 저장소 루트에서:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File deploy\backend2\domain-drafts\run-tests.ps1
```

- `--release 21 -Xlint:all -Werror`로 컴파일. 경고도 실패로 처리한다.
- 컴파일 결과는 저장소 밖 임시 폴더에 만들고 실행 후 삭제한다.
- 종료 코드 `0` = 컴파일과 테스트 모두 성공, `1` = 컴파일 실패 또는 테스트 실패.

## Plan 상태 전이

| 전이 | 메서드 | 근거 |
|---|---|---|
| (없음) → DRAFT | `Plan.draft(id, createdAt)` | P04가 DRAFT Plan 저장, plan_version=1 |
| DRAFT → SEALED | `plan.seal(sealedAt)` | P06이 DRAFT를 한 번 SEALED로 |
| (없음) → SEALED | `Plan.sealedWithoutDraft(id, now)` | P04 없이 P06 실행 시 새 SEALED Plan, version=1 |
| SEALED → * | 차단 (`IllegalStateTransitionException`) | SEALED 이후 변경 불가 |

- `version()`은 항상 1 (수정 API 없음). 낙관적 잠금 컬럼과는 별개다.
- 불변식: SEALED ↔ `sealedAt` 존재, `sealedAt ≥ createdAt`.

## Simulation 상태 전이

```
QUEUED ──toRunning──▶ RUNNING ──toRunning(SAVE_RESULT, ≤99)──▶ RUNNING(SAVE_RESULT)
  │  advance(같은 상태)    │  advance(같은 상태)                     │
  │                       │                                        ├─toCompleted─▶ COMPLETED (100)
  │                       │                                        └─toFallback──▶ FALLBACK  (100)
  └──────────┬────────────┘
             ├─toFailed(code)────▶ FAILED      (progress 유지, code 필수)
             └─toUnsupported(code)▶ UNSUPPORTED (progress 유지, code 선택)
terminal(COMPLETED/FALLBACK/FAILED/UNSUPPORTED) ─▶ 모든 전이 차단
```

값 조합 불변식(생성 시 항상 검사, DB CHECK 초안과 같은 규칙):
- progress 0~100. **COMPLETED/FALLBACK ↔ progress=100**, 그 외 0~99.
- terminal ↔ `currentStep = null` (terminal이면 반드시 null).
- FAILED는 `errorCode` 필수, COMPLETED/FALLBACK은 `errorCode = null`.

| 규칙 | 근거 |
|---|---|
| 6개 상태만, CANCELLED/SAVING 등 추가 금지 | CONTRACT 5 |
| QUEUED/RUNNING → UNSUPPORTED/FAILED | CONTRACT 5 |
| 결과 저장 전 RUNNING + SAVE_RESULT + progress ≤ 99, 저장 후 COMPLETED/FALLBACK·100·error null | CONTRACT 5 |
| 실패 진행률은 마지막 0~99 값 보존 | CONTRACT 5 |
| terminal에서 current_step=null, terminal 덮어쓰기 금지 | CONTRACT 5 |
| 접수 후 장애 원인을 status.error.code에 보존 | CONTRACT 5 |

## 계약 미확정으로 남긴 부분 (임의 확정하지 않음)

| 항목 | 이 초안의 처리 |
|---|---|
| 접수 직후 `current_step` 초기값 | 호출자가 지정 (`queued(step)`, null 허용) |
| UNSUPPORTED의 error 필수 여부 | 선택 (null 허용). DB 초안과 동일 |
| 진행률 감소 허용 여부 | 검사하지 않음 |
| QUEUED에서 PREDICT/SAVE_RESULT 단계, 비종료 상태의 step=null | 제한하지 않음 (openapi current_step nullable) |
| RUNNING → QUEUED 복귀 | 계약에 없어 전이 메서드를 제공하지 않음 |
| UNSUPPORTED progress | FAILED와 같이 마지막 값 유지 (계약은 "실패 진행률"만 언급) |
| `steps[]` 단계별 상태(C2 임시안) | 미구현 |

## 테스트 기록

**2026-10-13** — Windows PowerShell 5.1, JDK 21.0.9
- 컴파일(`-Xlint:all -Werror`) 성공, 38/38 PASS, 종료 코드 0.
- 실패 검출 대조(복사본): SAVE_RESULT 조건을 제거하면 2건 FAIL, 종료 코드 1. 임시 빌드 폴더 정리 확인.
