# OpenAI 가상인터뷰 — 최소 정보 전송 모드

## 기존 동작과 차이

> **2026-11-24 갱신:** 1차 가공 정보(LG 구성으로 뽑은 인물 범주·방문 가능성 %, LG 원본·수치 제외)의 외부 LLM 사용이 승인되어, Python 보조 프로세스 경로(`whatif.ai.interview-base-url`, 로컬 시연 `DEMO_INTERVIEW_ENABLED`)의 가상인터뷰를 OpenAI `gpt-6-luna`로 생성할 수 있다. 이 결과는 `provider=openai:gpt-6-luna`이고 `data_basis`가 없다(최소 정보 모드가 아님). 아래 최소 정보 모드는 Backend가 직접 생성할 때의 별도 경로로 그대로 유지한다.

기존 Python v3.2 `VirtualInterview`는 LG 구성비 기반 인물과 개별 서울서베이 응답을 프롬프트에 넣는다. 그 자료의 외부 전송 허가는 이 구현(최소 정보 모드)에서 가정하지 않는다. Python 방문객 예측은 변경하지 않고 항상 `interview=false`로 실행한다. 선택 인터뷰는 Backend 소유 `OpenAiInterviewGateway`에서 생성하며, 기존 Python 인터뷰의 검토된 JSON 부분집합으로 변환해 같은 Worker/JSONB/P08/화면을 사용한다.

외부로 보내는 동적 값은 **프로그램 유형 enum, 기간 일수, 운영요일 enum, 요금 종류 enum, 요청 인원**뿐이다. 프로그램명·설명 원문·시설명/ID·실제 날짜·목표층·예측 결과·LG 원본/집계·개별 설문·twin·페르소나 원자료는 보내지 않는다. 따라서 결과는 시설의 실제 관객을 재현한 인터뷰가 아니라 **일반 합성 인물의 최소 프로그램 조건에 대한 참고 의견**이다. 인터뷰는 방문객 예측에 반영하지 않는다.

실제 LLM 결과에는 `provider=openai:gpt-6-luna` 또는 `openai:gpt-6.1-terra`, `data_basis=SYNTHETIC_PERSONAS_MINIMAL_PROGRAM`이 필수다(Python 보조 프로세스 결과는 `data_basis` 없이 허용, 값이 있으면 이 값만 허용). mock을 성공 결과로 대체하지 않는다. 기존 local provider와 저장 결과는 계속 허용한다. `decision_card` 공개 차단은 유지한다.

## API와 모델

- 고정 공식 목적지: `https://api.openai.com/v1/chat/completions` (Base URL `/v1`). 키를 임의 URL로 전달하는 설정은 제공하지 않는다.
- 기본 `gpt-6-luna`, 명시적으로 선택할 수 있는 대안 `gpt-6.1-terra`. 자동 fallback 없음.
- Chat Completions 유지: `reasoning_effort=none`, `response_format={type:json_object}`, `store=false`.
- temperature/top_p/legacy max_tokens 미전송. `max_completion_tokens=min(16384, 1024+512*n)`.
- 한 작업당 정확히 한 번의 batch 요청으로 n=4~24개의 답변을 요구한다. 서버 재시도 없음. 비용이 들 수 있는 불확실한 요청을 자동 재전송하지 않는다.
- 기본 제한60초, 최대120초. 로컬 pilot은90초. Worker deadline의 남은 시간과 저장 여유를 넘지 않는다. 기존 Python 보조 프로세스 경로의 30초(최대) 정책과 별도다.

공식 근거(2026-11-17 확인): [GPT-6 호환성](https://developers.openai.com/api/docs/guides/latest-model), [Luna](https://developers.openai.com/api/docs/models/gpt-6-luna), [Terra](https://developers.openai.com/api/docs/models/gpt-6.1-terra), [Chat API](https://developers.openai.com/api/reference/resources/chat/subresources/completions/methods/create). 두 후보는 Chat Completions와 reasoning none을 지원한다. 현재 표준 요금 추정에 사용하는 100만 토큰당 입력/출력 단가는 Luna $0.10/$0.50, Terra $1.00/$5.00이다. 실제 청구서·캐시·리전·처리 등급에 따른 비용은 별도 확인한다.

## 설정

일반 Spring Boot Python-sync 경로에서 기존 REAL/출력 승인 조건을 충족한 후:

```properties
whatif.ai.openai-interview-enabled=true
whatif.ai.openai-interview.api-key-file=<repository 밖의 비밀 파일>
whatif.ai.openai-interview.model=gpt-6-luna
whatif.ai.openai-interview.timeout-ms=90000
whatif.ai.openai-interview.max-calls=3
whatif.ai.openai-interview.max-cost-usd=0.05
```

`api-key` 환경변수 주입도 지원하지만 파일/Secret 주입을 권장한다. `api-key-file`은 키 한 개만 담은 UTF-8 파일이다. 파일 경로나 키를 Git 설정에 넣지 않는다. `whatif.ai.interview-base-url`과 동시 설정하면 시작을 거부한다. Fixture·기본 MOCK/Manifest 승인을 대체하지 않는다.

`max-calls`는 같은 PostgreSQL의 **영속 시연 예산**으로 적용한다. 새 마이그레이션 `V202611170001__b2_openai_interview_ledger.sql`이 필요하다. 초기 상한은 전체3회/표준 요금 예상 비용$0.05이며 서버·클라이언트를 재생성해도 사용량은 유지된다. 환경 설정은 저장된 상한을 낮출 수만 있고 자동 증액·일별 초기화·예약 만료는 없다. 별도 DB는 별도 장부이므로 여러 DB/프로젝트 전체 결제 한도는 OpenAI 측에서도 관리해야 한다.

호출 전에 독립 트랜잭션으로 예약을 확정한다. 동일 simulation_id와 요청 해시의 완료 결과는 재사용하고, 다른 입력이나 미확정 호출은 재전송하지 않는다. 진행 중인 SENT 인터뷰가 있으면 다른 인터뷰는 INTERVIEW_BUSY로 보류한다. 타임아웃·응답 유실(UNCERTAIN)이 다른 인터뷰를 막는지는 아래 "타임아웃 뒤 상태와 운영자 해제"를 본다. DB/장부 오류 시 메모리 카운터로 대체하지 않고 외부 호출을 막되 기본 방문객 예측은 유지한다. 키가 없거나 인터뷰 OFF이면 예약·네트워크 호출0회다.

**확실한 미전송(NOT_SENT)만 예약 반환.** Gateway는 요청 본문을 HTTP 클라이언트에 넘기는 순간을 기록한다(`GatedBody`). java.net.http는 TCP 연결과 프록시 터널이 성립한 뒤에만 본문을 구독하므로, 본문이 한 번도 넘어가지 않은 실패(relay/bridge 중단으로 연결 거부, 터널 거부, 연결 전 시간 초과)는 공급자에게 과금 가능한 요청이 존재하지 않는다. 반대 방향은 보장하지 않는다: TLS 협상 중에도 본문을 구독할 수 있으므로(JDK 21.0.2·21.0.13 확인) TLS 실패는 구독 전에 끝난 경우에만 NOT_SENT이고, 나머지는 보수적으로 SENT로 남는다. 본문은 **최대 1회만** 넘겨준다. JDK 21.0.13+는 HTTP/2 GOAWAY가 미처리로 표시한 스트림의 POST를 스스로 1회 재전송하는데(`jdk.httpclient.enableAllMethodRetry`를 켠 경우도 같다), 이 두 번째 구독은 거부되어 해당 시도는 SENT/불확실로 끝난다. 예약 1건당 전송 1회를 유지하기 위한 규칙이다. 이때만 감사 기록에 `dispatch=NOT_SENT`를 남기고, 장부는 그 작업의 SENT 행을 `FAILED`/`NOT_SENT:<사유>`로 바꾸며 used_calls와 예약 비용을 1건만 되돌린다. 행과 공개 결과는 남으므로 같은 작업은 재전송되지 않고, 새 작업만 다시 시도할 수 있다. 본문이 넘어간 뒤의 모든 실패(응답 유실·타임아웃·5xx 등)는 기존대로 SENT/UNCERTAIN이며 환급·재전송하지 않는다. 5분 격리로 이미 UNCERTAIN(STALE_SENT_RELEASED)이 된 행, usage가 있는 행, COMPLETED 행은 NOT_SENT여도 되돌리지 않는다. 3회·$0.05 상한과 "설정은 낮추기만" 규칙은 그대로다. 공개 사유 코드는 바뀌지 않는다(PROVIDER_UNAVAILABLE 또는 INTERVIEW_TIMEOUT).

relay는 비스트리밍 응답을 기다리는 동안 데이터가 오가지 않으므로 유휴 종료 시간(`IDLE_SECONDS=130`)이 Backend HTTP 상한(최대120초)보다 길어야 한다. 이전 값35초는 35초 넘게 생성되는 응답을 끊어 과금만 되고 결과를 잃을 수 있었다. `openai-egress`·`openai-bridge`는 다른 서비스와 같이 `restart: unless-stopped`이다.

기존 P08 OpenAI 완료 결과도 마이그레이션에서 소급 계산한다. 과거 토큰 정보는 P08에 없으므로 각 건에 보수적인$0.05를 예약하고 LEGACY/usage_unknown으로 기록한다. 실제 과거 청구액을$0.05라고 주장하는 것이 아니다. 이전3회 결과가 있는 DB를 업그레이드하면 한도가 소진된 상태로 시작한다. 임의 삭제나 초기화 대신 담당자가 기존 usage/청구 기록을 확인하고 명시적으로 예산을 조정해야 한다. 이 코드에는 자동 해제/초기화 API가 없다.

입력 정책의 configured는 키 설정 여부일 뿐 권한·잔액·건강성 검증이 아니다. `openai_interview_budget`은 횟수·예상 비용을, `openai_interview_attempt`는 작업별 예약/결과/usage를 저장한다. committed_usd는 알려진 표준 예상 비용과 미확인 예약의 합계이며 실제 청구액이 아니다. 출력 토큰 한도와 입력 바이트 수+여유를 사용해 호출 전 비용을 예약하고, usage 확인 후에만 실제 보고 토큰 기준의 표준 예상 비용으로 정산한다. timeout/응답 유실은0원으로 처리하지 않는다.

로컬 격리 시연은 `deploy/local-ai-demo/compose.openai.yml`을 명시적으로 추가한다. 기본 Compose는 외부에 연결하지 않는다. API 키는 Backend에만 읽기 전용 마운트된다. Python/DB의 network=none을 유지한다. 새 relay는 api.openai.com:443 CONNECT만 허용하고 JVM이 TLS 인증서를 끝까지 검증한다. relay에는 키/모델/LG 자료를 마운트하지 않는다. `DEMO_OPENAI_SECRET_FILE`에는 Git 밖의 Secret 파일 경로, `DEMO_OPENAI_MODEL`에는 모델명을 설정한다. 별도 시험 인스턴스에서 실행한다.

운용은 `start-openai-demo.ps1`와 `demo-ops.ps1`(Linux는 `demo-ops.sh`)로 한다.
- 최초 기동: `start-openai-demo.ps1 -PrivateDir <dir> -SecretFile <키 파일>`. 현재 소스로 배포본과 인스턴스 전용 이미지(`cultureplus-demo-backend:openai-<id>`)를 만들고, `<dir>/openai.env`에 비밀 파일 경로·모델·이미지 이름과 검증한 이미지 ID·JDK 버전·소스 커밋을 기록한다(키 값은 기록하지 않음).
- 재기동: `start-openai-demo.ps1 -PrivateDir <dir>`. 기록된 이미지를 그대로 쓰며 Gradle·이미지 빌드를 하지 않는다. 태그가 다른 이미지로 바뀌었으면 기동을 거부한다. 새 이미지는 `-Rebuild`로만 만들며, 이때 backend 컨테이너만 새 이미지로 교체한다. 이전 이미지는 `<tag>-previous`로 남기고, 새 이미지가 기동·검증되기 전에는 `openai.env` 기록을 바꾸지 않는다. Gradle·이미지 빌드가 실패하면 아무것도 바뀌지 않고, 새 이미지가 검사·기동에 실패하면 태그·기록·backend를 이전 이미지로 자동 복귀한다. backend가 기록과 다른 이미지로 떠 있으면 재기동 시 backend만 기록된 이미지로 다시 만든다.
- `demo-ops.ps1 -Action status|logs|restart-backend|stop`은 `openai.env`가 있으면 `openai-bridge`·`openai-egress`를 함께 다룬다. `stop`은 볼륨을 지우지 않고, 같은 프로젝트의 남은 relay 컨테이너까지 정리한다.
- 두 PowerShell 스크립트는 Windows PowerShell 5.1에서 출력을 리디렉션해도(`*> log`) Docker 진행 메시지 때문에 중단되지 않는다.
- Compose는 셸 환경변수를 `--env-file`보다 우선하므로, `DEMO_BACKEND_IMAGE`·`DEMO_OPENAI_*`·`DEMO_INSTANCE_ID` 등 인스턴스 파일이 정하는 변수가 셸에 남아 있으면 세 스크립트(`demo-ops.sh` 포함) 모두 실행을 거부한다.

## 검증·실패·기록

- 답변 수/연속 index/관심도1~5/방문 의향 enum/필수 문자열·허용 길이·민감 패턴을 검증한다. 부분 답변·반올림한 인원·부족한 인원을 채워 반환하지 않는다.
- AUTH_FAILED(401/403), BILLING_LIMIT(한도429), RATE_LIMIT(일반429), PROVIDER_SERVER_ERROR(5xx), INTERVIEW_TIMEOUT, INVALID_INTERVIEW_RESULT, INTERVIEW_COUNT_MISMATCH, BUDGET_LIMIT을 구분한다.
- 인증/결제 한도는 현재 프로세스의 후속 인터뷰를 차단한다(재시작 전까지). 장부 기록 실패도 같다. timeout은 그 작업만 INTERVIEW_TIMEOUT으로 끝내고 프로세스를 차단하지 않는다. 별도 방문객 예측은 보존한다. 429/5xx도 자동 재시도하지 않는다.
- Python 보조 프로세스 경로(`whatif.ai.interview-base-url`)도 같다: HTTP 요청 시간 초과와 대기 시간 초과 모두 INTERVIEW_TIMEOUT으로 기록하고(PROVIDER_UNAVAILABLE 아님), 다음 요청은 정상 전송한다. 이 경로에는 장부가 없다.
- 시간 초과로 응답을 못 받으면 토큰/청구 비용은 알 수 없다. 0원이라고 기록하지 않는다.
- 로그에는 모델·시도 번호·인원·소요 시간·성공/오류 코드·토큰 사용량·표준 단가 예상 비용만 기록한다. 프롬프트·답변·키·HTTP 오류 본문은 기록하지 않는다. DISPATCHING은 시도 기록이며 공급자 수신/과금 확정 증거가 아니다.
- 추정 비용은 usage가 존재할 때만 계산한다. 캐시 할인을 반영하지 않은 표준 요금 추정이며 청구서 대체가 아니다.
- UI와 P08은 다음 안내를 유지한다: “본 인터뷰는 AI가 생성한 가상 응답이며, 실제 이용자를 대상으로 실시한 설문조사가 아닙니다.”

새로운 외부 API를 활성화하기 전에는 실제로 전송되는 필드 허용 목록과 비밀 로그 검사를 다시 수행한다. 시설별 LG 기반/설문 기반 인터뷰로 확장하려면 데이터 외부 전송 허용 범위를 먼저 확정해야 한다.

## 출력 품질 안정화

새 외부 응답은 필수 텍스트1~80자, NFKC 기준 URL/연락처/키/HTML/제어문자, 정보 미제공을 미공개 사실로 단정하는 표현, LG/실제 설문/검증 성능 주장, 과도한 동일 댓글 반복을 검사한다. 적어도 절반의 댓글 문자열이 달라야 한다. 이는 실제 인물 다양성이나 정확도를 검증하는 통계 기준이 아니다. 실패하면 INTERVIEW_QUALITY_REJECTED로 보류하며 답변을 고쳐 쓰거나 유료 재생성을 하지 않는다. 기존 저장 결과는 변경하지 않는다.

추가 상태: BUDGET_UNAVAILABLE(장부 확인 실패), INTERVIEW_ALREADY_DISPATCHED(같은 작업의 미확정 예약), INTERVIEW_REQUEST_CONFLICT(같은 작업·다른 입력), INTERVIEW_BUSY(다른 미확정 작업), INTERVIEW_QUALITY_REJECTED. 모두 기존 방문객 예측을 유지하는 선택 인터뷰 상태다.

운영 확인은 조회만으로 수행한다:

```sql
SELECT max_calls, used_calls, max_cost_usd, committed_usd FROM openai_interview_budget WHERE budget_id=1;
SELECT state, outcome, usage_known, count(*) FROM openai_interview_attempt GROUP BY state,outcome,usage_known;
```

금액은 표준 단가 추정이다. 가격·리전·실제 청구 차이와 과거 누락 기록이 있을 수 있으므로 OpenAI 프로젝트 사용량/청구서를 별도 대조한다. 시연 중에는 SENT/UNCERTAIN 작업을 임의로 삭제하거나 새 DB를 만들어 한도를 우회하지 않는다.

## 타임아웃 뒤 상태와 운영자 해제

### 현재 개발 정책: 유한 격리와 예약 보존

Backend2는 예약 생성 시점부터 5분까지 SENT/UNCERTAIN을 격리한다. HTTP 상한 120초보다 긴 안전 여유이며 공급자 계산 종료를 보장하는 시간은 아니다. 5분 지난 SENT는 예산 행 잠금 안에서 UNCERTAIN(STALE_SENT_RELEASED)으로 바꾼다. 이후 다른 simulation은 기존 횟수·예약 비용 상한 안에서 처리한다. 같은 simulation의 재전송은 계속 금지하며, 불확실 비용·used_calls를 줄이거나 행을 삭제하지 않는다.

지연 정산은 SENT 또는 STALE_SENT_RELEASED 행만 같은 잠금 순서로 한 번 반영한다. 정상 timeout으로 기록된 결과와 정산 완료 결과는 다시 덮어쓰지 않는다. 5분 안에는 INTERVIEW_BUSY가 정상이며, 5분 후에도 예약 때문에 BUDGET_LIMIT일 수 있다. 여러 DB/계정 전체 비용은 별도 관리한다. 아래 표와 수동 해제 절차는 이 변경 전 배포본에 대한 비교·복구 참고이며 새 개발본의 자동 격리를 우회하는 절차가 아니다.

타임아웃된 건(`INTERVIEW_TIMEOUT`, 장부 상태 UNCERTAIN)은 **그 simulation만** 정리한다: 예약 비용은 committed_usd에 남고, 같은 simulation을 다시 요청하면 저장된 INTERVIEW_TIMEOUT을 돌려주며 OpenAI로 재전송하지 않는다. Backend 프로세스는 timeout 때문에 차단되지 않는다(B1, 이 문서와 같은 PR).

DB 장부(`JdbcInterviewCallLedger`, B2 소유)의 처리는 B2 반영 여부에 따라 다르다.

| | B2 장부 수정 전(현재 main) | B2 장부 수정 후(제안) |
|---|---|---|
| UNCERTAIN 1건이 남음 | 다른 모든 인터뷰가 INTERVIEW_BUSY. 재시작해도 남는다 | 다른 인터뷰는 상한(횟수·예상 비용) 안에서 정상 전송 |
| 프로세스가 호출 중 종료돼 SENT가 남음 | 다른 모든 인터뷰가 INTERVIEW_BUSY. 재시작해도 남는다 | 생성 5분이 지나면 다음 예약 때 UNCERTAIN(`STALE_SENT_RELEASED`)으로 바뀌고 차단이 풀린다. 그 건은 재전송하지 않는다 |
| 운영자 수동 해제 | 필요(아래) | 필요 없음. 상한 소진(BUDGET_LIMIT)은 기존대로 담당자가 예산을 명시적으로 조정 |

B2 수정 전 수동 해제 절차(시연 담당자, 1건씩):

1. 막힌 건을 조회한다.
   ```sql
   SELECT simulation_id, state, outcome, usage_known, committed_usd, created_at, finished_at
   FROM openai_interview_attempt WHERE state IN ('SENT','UNCERTAIN') ORDER BY created_at;
   ```
2. SENT이면 생성 후 5분 이상 지났는지(호출 최대 120초) 확인한다. 진행 중일 수 있으면 기다린다.
3. OpenAI 프로젝트 사용량 화면에서 해당 시각의 요청·과금 여부를 확인한다. 확인 결과와 무관하게 비용 예약은 줄이지 않는다.
4. 행을 지우지 않고 상태만 FAILED로 바꾼다(FAILED는 다른 인터뷰를 막지 않는다). 원래 outcome은 뒤에 남긴다.
   ```sql
   BEGIN;
   UPDATE openai_interview_attempt
      SET state='FAILED', outcome=left(coalesce(outcome,'SENT_NO_FINISH')||';OPERATOR_RELEASED',80), finished_at=coalesce(finished_at,now())
    WHERE simulation_id='<1번에서 확인한 ID>' AND state IN ('SENT','UNCERTAIN')
      AND created_at < now() - interval '5 minutes';
   -- 1행인지 확인한 뒤 COMMIT, 아니면 ROLLBACK
   COMMIT;
   ```
5. `openai_interview_budget`의 used_calls·committed_usd는 바꾸지 않는다. 해제된 simulation을 다시 요청해도 기존 행 때문에 재전송되지 않는다: 타임아웃 건은 저장된 INTERVIEW_TIMEOUT을, 호출 중 종료된 SENT 건은 INTERVIEW_ALREADY_DISPATCHED를 돌려준다.

행 삭제, 새 DB로 우회, 예산 행 초기화는 하지 않는다(위 "운영 확인" 원칙과 같다).
