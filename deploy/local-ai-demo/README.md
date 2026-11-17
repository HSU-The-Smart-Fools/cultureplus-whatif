# 실제 Python v3.2 지속형 기술 시연 서버

**미승인 모델을 이용하는 기술 시연이다. 정식 REAL Manifest/as-of/모델 정확도 승인이 아니다.** 기본 Fixture 및 일반 bootJar와 분리되어 있다. Frontend의 새 결과 버전 대응은 별도 작업이다.

## 구조와 재사용

```text
브라우저/HTTP 클라이언트
  → localhost:18080 / 인증 Nginx gateway
  → 공유 Unix socket / socat bridge
  → 격리 namespace의 127.0.0.1:8080 Spring localDemo
  → 기존 DB Worker → 127.0.0.1:8000 실제 Python /simulate
  → 127.0.0.1:5432 PostgreSQL → P07/P08
```

AI의 `network_mode: none` namespace를 DB/백엔드/bridge가 공유한다. 네트워크 인터페이스는 lo뿐이다. gateway는 다른 네트워크에 있으며, API 전달 전용 Unix socket 외에는 AI namespace와 연결하지 않는다. AI/DB/백엔드의 TCP 포트를 publish하지 않는다. 외부 서비스에 접속 가능한 gateway에는 AI 모델·자료·평문 비밀번호를 마운트하지 않는다. Nginx는 고정된 백엔드만 전달하며 범용 CONNECT 프록시가 아니다.

기존 WorkerConfiguration, SimulationWorker, SyncExecutionStore, SynchronousJobProcessor, ResultSaver, P01~P08, B1 PythonSimulateClient/Mapper/Compatibility를 그대로 사용한다. 새 Worker나 예측 엔진을 만들지 않았다. 앱이 시작되면 기존 Worker 스케줄러가 동시1건/1초 tick으로 계속 동작한다. 일반 운영 부품의 REAL Manifest 검증 규칙은 변경하지 않았다.

## 실행 자료와 준비

필요한 것은 Docker Compose, 검토한 AI 실행 디렉터리, 신뢰한 SHA-256 inventory다. 모델/자료는 Git에 추가하지 않는다. 공개 코드·자료는 origin/main과 일치하는 파일, 비공개 LG parquet4개는 별도로 받은 동일 해시 파일을 사용한다.

inventory 형식은 `files: [{path, sha256, bytes?}, ...]`이며 path는 `ai/prototype/`로 시작하거나 실행 루트 기준 상대경로다. 현재 실행 묶음은52개 공개 파일+4개 비공개 집계파일이다. 임의 변경 파일을 현재 디렉터리에서 다시 해시해서 신뢰한 원본이라고 간주하지 않는다.

prepare.py는 읽기 전용 자료의 hash를 검사하고, facility_daily의2025년 요일별 zero-visitor 비율≥80%라는 **기존 Engine과 같은 규칙**으로 휴관 요일을 계산한다. 실제 공식 미래 운영 공지를 승인하는 기능은 아니다. policy의2026-11-17~2026-12-31은 시연 입력 허용 창이며 모델 정확도가 검증된 예측 범위가 아니다. 11/27 시연에는 시작일이 그날보다 미래여야 한다(예:12/07~12/20).

private 디렉터리는 반드시 저장소 밖에 두며 새 경로로 준비한다. 생성되는 값은 다음과 같다.

| 파일 | 의미 |
|---|---|
| inventory.json / policy.json | 자료 hash·시연 창·시설/휴관 메타데이터, 승인 Manifest 아님 |
| db_password / db_marker / init-guard.sql | 무작위 자격증명과 전용 DB 식별 표식 |
| http_password / htpasswd | 사용자 demo의 무작위 비밀번호와 bcrypt 검증 파일 |
| instance.json / compose.env | 인스턴스 ID와 로컬 마운트 경로·포트. 환경에 비밀번호를 직접 넣지 않음 |

비밀번호를 콘솔/보고서/Git에 출력하지 않는다. 로컬 로그인 시 private/http_password를 사용자만 직접 확인한다. private 폴더는 호스트에서 접근을 제한한다. Linux에서 컨테이너 UID10001이 읽어야 하는 개별 마운트 파일은 읽기 가능해야 하지만, private 상위 폴더는700으로 보호한다. 모델/자료는 컨테이너에서 항상 읽기 전용이다.

### Windows

저장소 루트 PowerShell에서 실행한다. 아래 경로는 실제 비공개 자료 경로로 대체한다.

```powershell
$private = 'C:\Private\cultureplus-demo'
.\deploy\local-ai-demo\prepare-demo.ps1 `
  -ArtifactDir 'C:\Private\verified-ai-runtime' `
  -ExpectedInventory 'C:\Private\verified-inventory.json' `
  -PrivateDir $private -Port 18080
.\deploy\local-ai-demo\start-demo.ps1 -PrivateDir $private -Build
.\deploy\local-ai-demo\demo-ops.ps1 -PrivateDir $private -Action status
node .\deploy\local-ai-demo\smoke.cjs $private
```

-Build는 Java21/Wrapper로 :app:localDemoDistribution을 만든 뒤 이미지를 빌드한다. 기존 JAVA_HOME이 없으면 이번 PC에서 확인한 .jdks/openjdk-21.0.2를 해당 프로세스에만 사용한다. 다른 PC에서는 자신의 JDK21 경로를 지정한다. 시스템 환경변수를 영구 변경하지 않는다.

### Linux

일반 런타임에는 Docker만 필요하다. 소스에서 Java 배포 자료를 만들 때만 JDK21/Gradle Wrapper가 필요하다. prepare는 Docker 안의 Python을 사용하므로 호스트 Python 패키지를 설치하지 않는다. 전체 smoke 도구는 선택적으로 호스트 Node18+가 필요하며 이번에는24로 검증했다.

```bash
bash deploy/local-ai-demo/prepare-demo.sh /private/verified-ai /private/inventory.json /private/demo-instance
# 소스 빌드 환경에서 backend의 ./gradlew :app:localDemoDistribution을 먼저 실행
bash deploy/local-ai-demo/start-demo.sh /private/demo-instance local
bash deploy/local-ai-demo/demo-ops.sh /private/demo-instance status
```

빌드 후 일반 bootJar에는 localdemo/localintegration 실행기나 시험 Manifest 생성기가 포함되지 않는지 verifyDemoIsolation 태스크가 검사한다. localDemoDistribution은 main+localDemo 출력과 production runtime JAR만 담는다. AI 이미지에는 Python 패키지만 있으며 모델·자료는 COPY하지 않는다.

## 시작 시 보호와 결과

실행기는 전용 JVM flag+DEMO_ACK, Docker/lo-only namespace, 전용 `cp_demo_<id>` DB 표식, 모델·자료 무결성, 상속된 Spring/JVM/API key 설정 혼입을 검사한다. 일반 애플리케이션의 profile을 바꾸는 것만으로 이 실행기를 켤 수 없다. private DB 표식은 Flyway 대상 public과 별도 schema에 있으며 기존 개발 DB를 선택하지 않는다.

현재 시연 P08 최상위는 `1.4.0-python-sync-compat.local-test.2`, 내부 compatibility_result는 `1.4.0-python-sync-compat.2`다. 기존 `.1` 저장 결과는 해당 버전으로 그대로 조회한다. `.2`는 prediction을 유지하면서 허용목록 기반 ai_insights를 별도로 추가한다. [확장 계약](../../backend/docs/ai/PYTHON_AI_INSIGHTS_V1.md)과 [합성 응답 예시](../../backend/docs/ai/examples/python-insights-v1/README.md)를 참고한다. manifest_approved=false, as_of_verified=null, model_accuracy_verified=false, production_approved=false다. 내부 data_mode REAL과 official_/snapshot_ 식별자 형식은 모델 사용 경로·기존 schema 표현이지 운영 승인이 아니다.

공식 관람객 수의 동일 미래 기간 Before/After이며 검증된 인과효과가 아니다. 원래 반올림 값·주차/기간 불일치 flag·원시 일별 결과 부재·구간 미승인·시간/텍스트/요금/목표층의 총량 미반영 고지를 유지한다. AI의 부가 인터뷰·추천·LG 세그먼트 값을 Public 예측으로 만들어 넣지 않는다.

## 운용·재시작·장애

```powershell
.\deploy\local-ai-demo\demo-ops.ps1 -PrivateDir $private -Action logs
.\deploy\local-ai-demo\demo-ops.ps1 -PrivateDir $private -Action restart-backend
.\deploy\local-ai-demo\demo-ops.ps1 -PrivateDir $private -Action stop
```

stop은 compose down만 실행하고 **--volumes를 사용하지 않는다**. 같은 private 디렉터리로 다시 시작하면 같은 named DB volume과 결과를 복원한다. 비밀번호/marker를 바꾼 채 기존 volume을 재사용하면 시작 검사가 실패한다. 새 인스턴스는 새 private 디렉터리·ID·DB volume을 사용한다. 기존 volume을 초기화하거나 삭제하지 않는다. AI의 종료 신호는 기존 CLI가 처리하는 SIGINT다.

NOT_SENT 작업은 재시작 후 기존 Worker가 안전하게 처리할 수 있다. RESULT_AVAILABLE은 기존 checkpoint 복구 정책을 사용한다. **SENT/UNCERTAIN은 자동 재전송·자동 해제하지 않는다.** timeout/응답 유실/통신 실패 후 같은 전용 endpoint의 새 작업도 fence될 수 있다. Backend만 재시작해도 이 상태는 없어지지 않는다. 완료로 위장하거나 SQL로 표식을 임의 삭제하지 않는다.

장애 진단은 해당 인스턴스의 compose ps/logs와 P07 error를 먼저 확인한다. 전용 DB에서 다음처럼 상태만 조사할 수 있다(실제 DB명은 instance.json).

```sql
select status,count(*) from simulation group by status;
select simulation_id,status,ai_request_jsonb->'_sync'->>'state' as sync_state
from simulation where ai_request_jsonb->'_sync'->>'state' in ('SENT','UNCERTAIN');
```

불확실 계산이 남았다면 원래 Python 프로세스의 종료와 잔여 계산 부재를 확인하고 원인·기존 DB를 보존한다. 이번 버전에는 감사 가능한 fence 해제 도구를 넣지 않았다. 시연 재개가 필요하면 명시적으로 새로운 AI 프로세스+새 DB 인스턴스로 분리하거나 Fixture 예비안을 사용한다. Fixture로 자동 전환하여 실제 결과처럼 표시하지 않는다.

로그는10MB×3으로 회전한다. Python runtime은 tmpfs이며 원문 오류 입력이 포함될 수 있으므로 외부 공유하지 않는다. Public 결과·DB 백업도 비공개로 취급한다. DB volume/백업의 보관 기간과 별도 접근 통제는 운영자가 정한다.

## 실제 검증 범위

2026-11-16 로컬 Docker에서 P01~P05, 서로 다른 P06 입력2건, 자동 QUEUED/RUNNING/COMPLETED, P07/P08, 전체 DB/P08 JSON 일치, 멱등/409, 지원 범위·입력 오류·휴관일 거절을 확인했다. 노출된7시설 모두 실제 계산을 실행했고 모델 휴관 요일 반영이 일치했다. Backend 재시작 전 NOT_SENT 작업 처리와 완료 결과 복원, 전체 compose down/up 후 결과 보존도 확인했다.

별도 인스턴스에서 실제 timeout과 AI 중단은 FAILED/UNCERTAIN, 결과 행0, 자동 재호출 없음, 후속 작업 fence를 확인했다. 일반 운영 Manifest 승인이나 모델 정확도/일정별80% coverage 시험은 아니다. Frontend 화면 E2E는 수행하지 않았다.

LG 집계4개를 제외한 별도 읽기 전용 사본은 `/simulate`500/INTERNAL_ERROR, lgu_fst_joint 읽기 단계 FileNotFoundError로 실패했다. 현재 코드를 그대로 쓰면서 LG 자료를 모두 빼도 같은 정상 응답이 나온다고 주장할 수 없다. 공개 모델/비공개 집계의 AWS 이전 허가는 별도이며 단순 가공으로 허가가 생기지 않는다.

## AWS Lightsail 준비 — 아직 실행하지 않음

같은 이미지의 Linux amd64 배포를 준비했다. 실제 검증한 아키텍처이므로 우선 x86_64 Ubuntu LTS를 선택한다. 후보4vCPU/8GB/320GB는 공식 표의 Compute-optimized Xlarge-8GB(public IPv4), 월84USD에 해당한다. 2026-11-16 확인이며 세금·추가 디스크/스냅샷·초과 전송량 등을 별도 확인하고, 생성 직전 서울 리전 콘솔의 가용성/요금을 다시 확인한다. [AWS 공식 번들 표](https://docs.aws.amazon.com/lightsail/latest/userguide/amazon-lightsail-bundles.html).

이번 작업은 AWS 생성/접속/업로드를 하지 않았다. **모델·LG 집계·파생 결과를 AWS로 이전하기 전 구체적 서면 사용 허가가 먼저 필요하다.** start-demo.sh aws는 운영자의 명시적 확인값과 private/aws-authorization-reference.txt를 요구한다. 이것이 법적 승인 검증이나 정식 REAL Manifest 승인을 대신하지 않는다. 자료 전송 기능은 스크립트에 없다.

허가 후 절차:

1. 로컬에서 검증한 앱/AI 환경/edge 이미지의 ID·digest를 기록하고 같은 이미지를 사용한다. 모델·자료·credential은 이미지에 포함하지 않는다. 필요하면 `docker image save --output ...`로 **로컬** 묶음을 만든다. 업로드는 별도 승인 절차다.
2. 승인된 자료와 신뢰 inventory를 비공개 디렉터리에 배치하고 Linux prepare로 새 private 인스턴스를 만든다. 소스의 private 파일·로컬 비밀번호를 Git/공개 registry에 넣지 않는다.
3. 사용할 이미지와 caddy:2-alpine을 준비한다. AWS 모드는 --no-build/--pull never로 실행해 검증된 이미지를 재사용한다.
4. 소유 DNS를 Lightsail 고정 IP에 연결하고 DEMO_DOMAIN을 설정한다. compose.aws.yml의 Caddy가80→443 리디렉션과 인증서를 처리하고 인증 gateway로 전달한다. 인증 비밀번호는 HTTPS에서만 입력한다.
5. Lightsail/호스트 방화벽은 SSH22를 관리 IP로 제한하고80/443만 Caddy용으로 허용한다.8000/5432/8080/8081/18080은 인터넷에 열지 않는다. 기존 SSH 접근을 확인한 뒤 방화벽을 적용한다.
6. 명시적으로 `DEMO_AWS_TRANSFER_AUTHORIZATION_CONFIRMED=YES`와 실제 승인 근거 참조 파일을 준비한 후 `bash start-demo.sh PRIVATE aws`. AWS 정지는 `bash demo-ops.sh PRIVATE stop aws`로 수행한다. named volumes는 보존한다.
7. 외부 HTTPS 인증/방화벽, P01~P08 실제 값·미승인 배너, DB/P08 동일성, 반복 요청, 재시작, 자원/로그/DB 백업을 AWS에서 다시 검증한다. 로컬 결과가 AWS 성능이나 HTTPS 검증을 대신하지 않는다.

현재 Caddy는 API gateway만 전달하며 Frontend를 호스팅하거나 새 결과 화면을 구현하지 않았다. Frontend팀이 local-test 봉투 처리와 공식 관람객/반올림/미검증 고지를 구현한 뒤 정적 배포 자료와 도메인 라우팅을 통합해야 한다. 실제 웹사이트 최종 E2E는 그 이후다.
