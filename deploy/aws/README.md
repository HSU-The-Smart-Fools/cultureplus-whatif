# AWS 1차 배포 (MOCK) — Lightsail Ubuntu

서버 한 대에서 `docker compose` 하나로 화면·API·DB를 띄운다. 실제 AI 서버·LG 데이터는 이번 범위 밖이며, 결과는 **MOCK 가상 수치**(17,200 → 19,900명, +15.7%)다.

```
브라우저 ──80/443──▶ proxy (Caddy + 프론트 dist)
                        ├─ /        → 정적 파일 (없는 경로는 index.html)
                        └─ /api/*   → backend:8080 (Spring Boot, 내부망)
                                         └─ db:5432 (PostgreSQL 16, 내부망, 볼륨 유지)
```

| 파일 | 내용 |
|---|---|
| `compose.yml` | db · backend · proxy 3개 서비스, healthcheck, 볼륨 |
| `Caddyfile` | 라우팅, SPA fallback, 자동 HTTPS(DOMAIN), 기본 인증(선택) |
| `Dockerfile.backend` (+ `.dockerignore`) | JDK 21로 bootJar 빌드 → JRE 21 실행. `deploy/backend2/Dockerfile` 복사본 |
| `Dockerfile.frontend` (+ `.dockerignore`) | Node 22로 `vite build` → Caddy 이미지에 dist 복사 |
| `.env.example` | 필요한 변수 전부(비밀값은 빈칸). `.env`는 Git에 올라가지 않는다(루트 `.gitignore`의 `.env`) |

외부에 열리는 포트는 **proxy의 80/443뿐**이다. db(5432)·backend(8080)·Actuator(8081)·proxy healthcheck(2080)는 호스트에 열리지 않는다.

---

## 1. Lightsail 인스턴스 준비

- 이미지: **Ubuntu 24.04 LTS**(22.04도 가능)
- 크기: **2 GB RAM 이상 권장.** 서버에서 Gradle·npm 빌드를 하므로 1 GB는 빌드 중 메모리 부족이 난다(1 GB라면 아래 스왑 추가 필수). 실행 중 사용량은 약 0.5 GB(backend ~380 MB).
- **고정 IP(Static IP)** 를 만들어 인스턴스에 연결한다.
- Networking → IPv4 방화벽: `SSH 22`, `HTTP 80`, (도메인을 쓰면) `HTTPS 443` 허용. 5432·8080은 열지 않는다.

SSH 접속 후(1 GB 인스턴스이거나 빌드가 죽으면) 스왑 2 GB 추가:

```bash
sudo fallocate -l 2G /swapfile && sudo chmod 600 /swapfile
sudo mkswap /swapfile && sudo swapon /swapfile
echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab
```

## 2. Docker 설치 (Docker 공식 apt 저장소)

```bash
sudo apt-get update
sudo apt-get install -y ca-certificates curl git
sudo install -m 0755 -d /etc/apt/keyrings
sudo curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc
sudo chmod a+r /etc/apt/keyrings/docker.asc
echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/ubuntu $(. /etc/os-release && echo "$VERSION_CODENAME") stable" \
  | sudo tee /etc/apt/sources.list.d/docker.list > /dev/null
sudo apt-get update
sudo apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin

sudo usermod -aG docker $USER   # sudo 없이 docker 사용. 적용하려면 로그아웃 후 다시 SSH 접속
docker version && docker compose version
```

서버에 JDK·Node를 설치할 필요는 없다(빌드는 컨테이너 안에서 한다).

## 3. 소스 받기

```bash
git clone https://github.com/HSU-The-Smart-Fools/cultureplus-whatif.git
cd cultureplus-whatif
git checkout main            # 배포할 브랜치/태그
cd deploy/aws
```

비공개 저장소라면 GitHub 개인 토큰(읽기 권한) 또는 Deploy key로 clone한다. 토큰을 파일에 저장하지 않는다.

## 4. `.env` 작성

```bash
cp .env.example .env
chmod 600 .env
nano .env
```

반드시 채울 것:

| 변수 | 값 |
|---|---|
| `DB_PASSWORD` | 긴 임의 문자열. 예: `openssl rand -base64 24` 결과 |
| `PUBLIC_ORIGIN` | 도메인 없음: `http://<고정 IP>` / 도메인: `https://<도메인>` (끝에 `/` 없이) |
| `DOMAIN` | 도메인이 있으면 입력(자동 HTTPS), 없으면 비움(HTTP만) |

나머지는 기본값 그대로 두면 된다. `WHATIF_DEMO_FORECAST_ORIGIN=2026-10-14`는 MOCK 시나리오의 고정 기준일이며 바꾸면 시뮬레이션이 FAILED가 된다.

### (선택) 기본 인증 켜기

```bash
docker run --rm caddy:2-alpine caddy hash-password --plaintext '<사용할 비밀번호>'
```

출력된 해시(`$2a$14$...`)를 `.env`에 **작은따옴표로 감싸서** 넣는다(따옴표가 없으면 compose가 `$...`를 변수로 해석해 해시가 깨진다).

```
BASIC_AUTH_ENABLED=true
BASIC_AUTH_USER=demo
BASIC_AUTH_HASH='$2a$14$....'
```

적용: `docker compose up -d proxy`. 끄려면 `BASIC_AUTH_ENABLED=false` 후 같은 명령.

## 5. 실행

```bash
docker compose up -d --build --wait
```

- 첫 빌드는 Gradle·npm 의존성을 받느라 5~15분 걸린다(2 GB 기준). 이후 빌드는 캐시로 빨라진다.
- `--wait`는 db → backend → proxy가 모두 healthy가 될 때까지 기다린다. backend는 db가 healthy일 때만 시작한다.

## 6. 확인

```bash
docker compose ps                     # 3개 모두 (healthy), PORTS에 80/443은 proxy만

# 서버 안에서
curl -s -o /dev/null -w '%{http_code}\n' http://localhost/                    # 200 (화면)
curl -s -w '\n%{http_code}\n' http://localhost/api/v1/facilities              # 200, "data_mode":"MOCK"
curl -s -w '\n%{http_code}\n' http://localhost/api/v1/nope                    # 404, {"error":{"code":"ROUTE_NOT_FOUND",...}}
curl -s -o /dev/null -w '%{http_code}\n' -X POST -H "Origin: $(grep ^PUBLIC_ORIGIN .env | cut -d= -f2)" \
  -H 'Content-Type: application/json' -d '{}' http://localhost/api/v1/simulations/validate   # 400(VALIDATION_ERROR). 403이면 CORS 문제

# 내 PC에서
curl -s -o /dev/null -w '%{http_code}\n' http://<고정 IP>/api/v1/facilities    # 200
```

(DOMAIN을 넣었다면 `http://localhost` 대신 `https://<도메인>`으로 확인한다. 서버 안 `http://localhost`는 도메인 사이트와 맞지 않는다.)

## 7. MOCK 시나리오 확인 (브라우저)

`PUBLIC_ORIGIN` 주소로 접속한다. 상단에 노란 **MOCK** 배너가 보여야 한다.

| # | 할 일 | 기대 결과 | API |
|---|---|---|---|
| 1 | 첫 화면 → "프로젝트 검증 시작하기" | 입력 화면(조건 미리 채워짐), MOCK 배너 | P01~P03 |
| 2 | "검증 시작하기" | 확인 창: "추천 속성 없음", 참고 `MOCK_ONLY` | P04·P05 |
| 3 | "이 조건으로 검증 시작" | 진행률·3단계 갱신 → 100% | P06·P07 |
| 4 | "검증 결과 보기" | **17,200 → 19,900명, +2,700명, +15.7%**, "범위 미검증" | P08 |
| 5 | 결과 화면에서 새로고침 | 같은 결과(새 실행 없음) | P08 |

처음부터 다시: 브라우저 개발자도구 Console에서 `localStorage.clear()` 후 새로고침.

## 8. 로그

```bash
docker compose logs -f --tail=100            # 전체
docker compose logs -f backend               # 백엔드(요청 ID로 검색: grep REQ_...)
docker compose logs -f proxy                 # 접근 로그, 인증서 발급
```

## 9. 업데이트 · 중지

```bash
# 새 코드 반영
git pull && docker compose up -d --build --wait

# 중지(컨테이너만 삭제, DB·인증서 볼륨 유지)
docker compose down

# 다시 시작
docker compose up -d --wait
```

`docker compose down -v`는 **DB 데이터와 HTTPS 인증서까지 지운다.** 인증서를 자주 지우면 Let's Encrypt 발급 제한에 걸릴 수 있으니 필요할 때만 쓴다.

## 10. 자주 나는 문제

| 증상 | 원인 · 대처 |
|---|---|
| `DB_PASSWORD를 .env에 넣으세요` | `.env`가 없거나 `DB_PASSWORD`가 비어 있음. `deploy/aws` 안에서 실행했는지 확인 |
| 빌드 중 `Killed` / exit 137 / Gradle daemon 사라짐 | 메모리 부족. 1장의 스왑 추가 또는 2 GB 이상 인스턴스 |
| backend가 `unhealthy`·재시작 반복 | `docker compose logs backend`. DB 비밀번호 불일치(아래), Flyway 오류 확인 |
| DB 비밀번호를 바꿨더니 접속 실패 | Postgres는 **처음 볼륨을 만들 때**의 비밀번호를 유지한다. 원래 값으로 되돌리거나, 데이터가 필요 없으면 `docker compose down -v` 후 다시 up |
| 화면에 `CORS` / API가 403 | `PUBLIC_ORIGIN`이 브라우저 주소창의 출처(scheme·host·port)와 다름. 고친 뒤 `docker compose up -d backend` |
| 시뮬레이션이 FAILED | `WHATIF_DEMO_FORECAST_ORIGIN`이 `2026-10-14`가 아님. 고친 뒤 `docker compose up -d backend` |
| 화면에 `CONFIG_MISSING` 또는 MOCK 배너 없이 가짜 데이터 | 프론트 빌드 설정 문제. `docker compose build --no-cache proxy && docker compose up -d proxy` |
| HTTPS 인증서 발급 실패(`proxy` 로그에 acme 오류) | DNS A 레코드가 고정 IP를 가리키는지, Lightsail 방화벽 80·443 열림 확인. DNS 반영 전이면 `DOMAIN`을 비우고 HTTP로 먼저 운영 |
| `http://<IP>`로 접속 안 됨(DOMAIN 설정 후) | DOMAIN을 넣으면 그 도메인으로만 응답한다. 도메인으로 접속 |
| 기본 인증이 계속 실패 | `.env`의 해시를 작은따옴표로 감쌌는지 확인. 바꾼 뒤 `docker compose up -d proxy` |
| `bind: address already in use` (80/443) | 서버에 nginx·apache 등이 떠 있음. `sudo ss -ltnp | grep -E ':80|:443'` 확인 후 중지 |
| `additional privileges requested: --allow=fs.read=...` | compose 폴더 밖 Dockerfile을 참조할 때 나는 오류. 이 폴더의 `Dockerfile.backend`를 쓰므로 정상 구성에서는 나지 않는다 |
