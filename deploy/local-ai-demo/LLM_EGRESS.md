# 외부 LLM 통로 (compose.llm-egress.yml)

Python 가상인터뷰 프로세스(`interview-ai`, 포트 8001)가 외부 LLM API(Gemini / OpenAI / 공개 https OpenAI 호환 주소)를
호출할 수 있게 하는 **선택형** overlay입니다. 기본 compose는 LLM을 호출하지 않으며, 이 파일을 명시적으로 얹을 때만 열립니다.

```
[ai 네임스페이스: network=none]                         [llm-egress 네트워크]
 ai(8000, 예측) · db · backend · interview-ai(8001)
   └─ HTTPS_PROXY=http://127.0.0.1:8012
        llm-bridge (socat 127.0.0.1:8012) ── unix socket ── llm-egress (proxy.py) ──> 허용 호스트:443
```

- `ai`/`db`/`backend`/`interview-ai`는 계속 `network_mode: none`(공유 ai 네임스페이스)입니다. 바깥 네트워크가 있는 것은 `llm-egress` 하나뿐이고, 키·아티팩트·LG 데이터는 마운트되지 않습니다.
- 릴레이는 `CONNECT 호스트:포트 HTTP/1.0|1.1`만 받고, 허용 목록에 **정확히** 있는 (호스트, 포트)만 통과시킵니다. TLS는 Python 안에서 끝까지 유지되며 릴레이는 내용을 보지 않습니다.
- 로그에는 시작 시 허용 목록 한 줄만 남습니다. 헤더·본문·요청별 기록은 없습니다.

## 동시 사용 불가

| 조합 | 가능 여부 | 이유 |
|---|---|---|
| `compose.yml` + `compose.llm-egress.yml` | 가능 | 이 문서의 기본 형태 |
| + `compose.llm-egress-ai.yml` | 선택 | 예측 프로세스(ai)에도 같은 설정을 줄 때만 (아래 참고) |
| + `compose.llm-potential.yml` | 선택 | 흥행 잠재력 참고 등급(#45). ai에 LLM 설정과 `WHATIF_POTENTIAL=auto`를 줍니다. `compose.llm-egress-ai.yml`과 같은 ai 설정을 담고 있으므로 둘 중 하나만 얹습니다. |
| + `compose.openai.yml` | **불가** | 둘 다 backend 인터뷰 경로를 바꿉니다. Backend OpenAI 최소 모드와 Python 인터뷰 중 하나만 쓰세요. |
| + `compose.local-llm.yml` | **불가** | 같은 `interview-ai` 서비스를 정의하며, local-llm의 `GEMINI_API_KEY: ""`가 합쳐지면 키 파일이 무시됩니다. |

`demo-ops.ps1`/`start-openai-demo.ps1`은 이 overlay를 모릅니다. 아래처럼 같은 `-f` 목록으로 `docker compose`를 직접 사용하세요.

## 허용 목록 (`DEMO_EGRESS_ALLOW`)

- 기본값: `api.openai.com,generativelanguage.googleapis.com`
- 항목은 정확한 호스트명, 선택적으로 `:포트`(기본 443). 예: `api.openai.com,llm.example.org,gpu.example.net:8443`
- 시작 시 거부(컨테이너가 exit 2로 종료): 빈 값/빈 항목, 와일드카드(`*`), IP 리터럴, `localhost`·`.localhost`·`.local`·`.internal`·`.home.arpa`, 스킴·경로가 붙은 값.
- 실행 중에도 허용 호스트가 사설·루프백·링크로컬·CGNAT(100.64/10, Tailscale 포함)·예약 주소로 해석되면 403으로 거부하고 연결하지 않습니다.
- `compose.openai.yml`의 Backend 전용 릴레이(`openai-egress`)는 `api.openai.com`으로 고정되어 있어 이 기본값의 영향을 받지 않습니다.

## 준비 파일 (둘 다 `<PrivateDir>`, 저장소 밖)

`<PrivateDir>\llm.env` — **비밀**. `interview-ai`에 `/run/private/llm.env:ro`로 마운트되고 Python이 `WHATIF_ENV_FILE`로 읽습니다.

```ini
# 사용하는 provider의 키만 적습니다.
GEMINI_API_KEY=<your-gemini-key>
# OPENAI_API_KEY=<your-openai-key>
# WHATIF_LLM_API_KEY=
#   자리 표시만입니다. 현재 Python 코드는 이 값을 읽지 않습니다(provider=local은 Authorization을 보내지 않음).
#   AI 코드가 WHATIF_LLM_API_KEY -> "Authorization: Bearer" 를 지원하도록 수정된 뒤에만 의미가 있습니다.
```

키는 compose `environment`에 절대 넣지 마세요(빈 값도 안 됨). Python은 키 파일을 `os.environ.setdefault`로 읽으므로 Compose가 넣은 값(빈 문자열 포함)이 파일보다 우선합니다.
컨테이너는 uid 10001로 실행되므로 Linux 호스트에서는 이 파일이 그 uid에게 읽혀야 합니다.

`<PrivateDir>\llm-egress.env` — 비밀 아님. compose 변수입니다.

```ini
DEMO_LLM_PROVIDER=gemini                 # gemini | openai | local
DEMO_LLM_MODEL=gemini-3.5-flash-lite     # provider에 맞는 모델명 (필수, 빈 값 불가)
# DEMO_LLM_URL=https://llm.example.org/v1/chat/completions   # provider=local일 때만, https만 허용
# DEMO_EGRESS_ALLOW=api.openai.com,generativelanguage.googleapis.com,llm.example.org
# DEMO_LLM_BUDGET_USD=0.50               # provider=openai 비용 상한(컨테이너 재시작 시 장부 초기화)
# DEMO_LLM_PROXY_PORT=8012
```

`DEMO_LLM_URL`을 쓰면 그 호스트(와 443이 아닌 경우 포트)를 `DEMO_EGRESS_ALLOW`에 직접 추가해야 합니다. `http://` 주소는 `interview-ai`가 시작을 거부합니다.

## 실행 (Windows PowerShell)

`prepare-demo.ps1`로 만든 인스턴스(`<PrivateDir>\compose.env`)가 있다고 가정합니다.

```powershell
cd <repo>\deploy\local-ai-demo
$priv = 'D:\cp-demo-private\inst1'      # 예시 경로
# compose.env 값을 셸 변수가 덮어쓰지 않도록, 남아 있는 DEMO_* 변수는 먼저 지웁니다.
Get-ChildItem Env:DEMO_* | Remove-Item

$dc = @('compose','--env-file',"$priv\compose.env",'--env-file',"$priv\llm-egress.env",
        '-f','compose.yml','-f','compose.llm-egress.yml')

docker @dc config --quiet                                   # 설정 검증(출력 없음 = 정상)
docker @dc up -d --no-build --pull never --wait --wait-timeout 180
docker @dc ps
docker @dc logs --tail 20 llm-egress                        # "llm-egress allow: ..." 한 줄 확인
docker @dc down --timeout 30 --remove-orphans               # 정지 (--volumes 사용 금지)
```

예측 프로세스에도 붙이려면 `$dc`에 `'-f','compose.llm-egress-ai.yml'`을 추가합니다.
`docker compose config`(옵션 없이)는 결과 설정 전체를 출력합니다. 키는 파일로만 전달되므로 출력에 나오지 않지만, 공유 전에 확인하세요.

## AI 서버 가상인터뷰 + 흥행 잠재력 함께 쓰기 (OpenAI)

`<PrivateDir>\llm-egress.env` 예:

```ini
DEMO_LLM_PROVIDER=openai
DEMO_LLM_MODEL=gpt-6-luna
DEMO_EGRESS_ALLOW=api.openai.com
DEMO_LLM_BUDGET_USD=0.50
```

`<PrivateDir>\llm.env`에는 `OPENAI_API_KEY=...` 한 줄만 둡니다. `compose.openai.yml`을 쓰던 인스턴스라면 먼저
`demo-ops.ps1 -Action stop`으로 내리고, `demo-ops`가 OpenAI overlay를 다시 얹지 않도록 `<PrivateDir>\openai.env`를 다른 이름으로 옮깁니다.

```powershell
$dc = @('compose','--env-file',"$priv\compose.env",'--env-file',"$priv\llm-egress.env",
        '-f','compose.yml','-f','compose.llm-egress.yml','-f','compose.llm-potential.yml')
docker @dc config --quiet
docker @dc up -d --build --pull never --wait --wait-timeout 240
```

`--build`는 backend 이미지(`cultureplus-demo-backend:local`)를 현재 `backend/backend2/app/build/local-demo`로 다시 만듭니다
(먼저 `gradlew :app:localDemoDistribution`). 확인한 것(로컬 Windows Docker, 2026-11-25): ai·interview-ai는 네트워크 인터페이스 `lo`만 있음,
릴레이는 `api.openai.com`만 200, 그 밖의 호스트는 403, ai `/simulate`가 제목이 유명 전시인 기획안에 `BLOCKBUSTER_POTENTIAL`을 돌려줌,
`openai-egress/test_proxy.py` 11개 통과(Linux 이미지 안에서 실행. Windows Python에는 Unix 소켓 서버가 없어 실행되지 않음),
interview-ai `/simulate`(interview=true, 8명)가 17.6초에 `COMPLETED`(provider `openai:gpt-6-luna`, LG 구성 패널 답변)로 응답.

interview-ai는 `WHATIF_POTENTIAL=0`입니다. Backend는 이 프로세스 응답에서 `result.interview`만 쓰므로, 켜 두면 흥행 등급 LLM 3회가
인터뷰마다 한 번 더 호출되어 비용과 시간(인터뷰 상한 30초)만 늘어납니다. 흥행 등급은 예측 프로세스(ai)가 계산합니다.

AI 호출이 LLM 때문에 길어지므로(예측 13~38초) 시연 실행기의 worker lease는 30초입니다(`LocalAiDemoApplication`, 계약 기본값과 같음).
이전 값 3초에서는 heartbeat(lease/3)가 3초 넘게 밀리면 lease가 끝나 진행 중인 AI 호출이 끊기고, 그 작업이 `UNCERTAIN`으로 남아
이후 작업이 모두 막혔습니다(2026-11-24 실제 발생). lease 갱신 실패는 이제 `SynchronousJobProcessor` WARN 로그로 남습니다.

## 예측 컨테이너(ai)에 붙이기 — 기본은 붙이지 않음

- 릴레이는 네트워크상 이미 ai 네임스페이스의 127.0.0.1:8012에 열려 있습니다. `compose.llm-egress-ai.yml`은 `ai`에 프록시 설정·provider/모델·키 파일을 **주는** 것입니다.
- `compose.yml`의 `GEMINI_API_KEY: ""` 등은 `!reset`으로 제거합니다 → **Docker Compose 2.24 이상 필요**.
- 핵심 예측은 interview=false로 동작하므로 일반적으로 필요 없습니다. 예측 경로에서 LLM을 쓰는 기능(예: 개념 조정)을 시험할 때만 사용하세요.

## 한계와 금지 사항

- **provider=local은 Authorization 헤더를 보내지 않습니다.** 인증이 필요한 외부 OpenAI 호환 엔드포인트(NVIDIA 클라우드 등)는 이 통로로 호출할 수 없습니다. 이를 피하려고 **인증 없는 엔드포인트를 인터넷에 여는 것은 금지**입니다. AI 코드가 `WHATIF_LLM_API_KEY` → `Authorization: Bearer`를 지원하도록 수정된 뒤에 사용하세요.
- **외부 GPU 서버는 공개 https 호스트만 가능합니다.** 사설 IP, Tailscale(100.64/10, `*.ts.net`이 사설 주소로 해석되는 경우), LAN IP나 그런 주소로 해석되는 이름은 릴레이가 거부합니다.
- `compose.llm-egress-ai.yml`은 Docker Compose 2.24 이상이 필요합니다.
- 허용 목록은 목적지만 제한합니다. 허용 호스트로 무엇을 보내는지는 검사하지 않으며, ai 네임스페이스의 모든 프로세스(backend, db 포함)가 이 릴레이를 쓸 수 있습니다.
- OpenAI 비용 장부(`/runtime/openai_spend.json`)는 tmpfs라 컨테이너 재시작 시 초기화됩니다. `DEMO_LLM_BUDGET_USD`는 실행당 상한입니다.
- 이 구성은 단위 테스트, `docker compose config`, 로컬 릴레이 CONNECT 검사로 확인했습니다. 실제 컨테이너 기동과 모델 응답(E2E)은 아직 검증되지 않았습니다.
