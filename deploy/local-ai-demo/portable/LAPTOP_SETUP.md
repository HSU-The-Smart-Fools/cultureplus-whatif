# What-if Simulator 노트북 예비 실행 안내 (CPU)

평소 시연은 **집 데스크탑(GPU)** 이 계산하고 노트북은 Tailscale로 화면만 연다(`http://<데스크탑 Tailscale 이름>:5190`).
이 안내는 데스크탑 연결이 안 될 때 **노트북 혼자** 시연 환경을 켜는 예비 방법이다. 계산은 노트북 CPU로 한다.

## 0. 준비물 (미리 한 번만)
- 노트북: Windows 10/11, **메모리 16GB 이상**, 디스크 여유 15GB 이상
- **Docker Desktop**(WSL2) 설치 → 실행해 둔다
- **Node.js 18 이상** 설치 (화면 서버용. `node_modules` 는 묶음에 들어 있어 인터넷 없이도 된다)
- 데스크탑에서 만든 **묶음 폴더**(`make-bundle.ps1` 결과)를 **개인 USB** 로 받는다
  - API 키(`seed\llm.env`)와 LG 집계 자료가 들어 있다. 공유 드라이브·메신저·git 에 올리지 않는다.

## 1. 묶음 풀기
묶음 폴더를 `C:\whatif-demo\` 로 복사한다. 아래 명령은 모두 **PowerShell** 에서 실행한다.

```powershell
cd C:\whatif-demo
docker load -i images\demo-images.tar        # 시연 이미지 4개 불러오기 (수 분)
```

## 2. 시연 환경 준비 (처음 한 번)
```powershell
cd C:\whatif-demo\cultureplus-whatif
powershell -ExecutionPolicy Bypass -File deploy\local-ai-demo\prepare-demo.ps1 `
  -ArtifactDir C:\whatif-demo\cultureplus-whatif\ai\prototype `
  -ExpectedInventory C:\whatif-demo\seed\verified-inventory.json `
  -PrivateDir C:\whatif-demo\private -Port 18090 `
  -SkipBuild -WindowFirst 2022-01-01 -AllowPast -LgPublic -AiTimeoutMs 150000
Copy-Item C:\whatif-demo\seed\llm.env C:\whatif-demo\private\llm.env
Copy-Item deploy\local-ai-demo\portable\llm-egress.env.example C:\whatif-demo\private\llm-egress.env
if (-not (Test-Path frontend\.env)) { Copy-Item deploy\local-ai-demo\portable\frontend.env.example frontend\.env }
```
- `-SkipBuild`: 1단계에서 불러온 이미지를 그대로 쓴다(빌드·인터넷 불필요).
- `-WindowFirst 2022-01-01 -AllowPast`: 스투파(2023) 같은 과거 실증 시나리오 입력 허용.
- `-LgPublic`: 관객층 분석 카드 표시. `-AiTimeoutMs 150000`: AI 대기 150초.
- `C:\whatif-demo\private` 는 **새 폴더**여야 한다(이미 있으면 거절). 다시 준비하려면 다른 이름을 쓴다.

## 3. 켜기 (시연할 때마다)
```powershell
powershell -ExecutionPolicy Bypass -File C:\whatif-demo\cultureplus-whatif\deploy\local-ai-demo\portable\start-demo-server.ps1 -PrivateDir C:\whatif-demo\private
```
- 끝에 `READY: open http://127.0.0.1:5190` 이 나오면 브라우저로 연다. **CPU 는 예열이 길어 5~10분** 걸릴 수 있다.
- 진행 상황: `C:\whatif-demo\private\server.log`, 상태: `server-status.txt` (`READY` / `FAILED …`).
- 첫 시뮬레이션 전에 시연 시나리오를 한 번씩 돌려 두면 당일 응답이 빠르다.

## 4. 끄기
```powershell
cd C:\whatif-demo\cultureplus-whatif\deploy\local-ai-demo
docker compose --env-file C:\whatif-demo\private\compose.env --env-file C:\whatif-demo\private\llm-egress.env `
  -f compose.yml -f compose.llm-egress.yml -f compose.llm-egress-ai.yml -f compose.adopted-demo.yml down --timeout 30
```
화면 서버·인증 중계 창은 작업 관리자에서 `node` 를 끝내거나 노트북을 재시작하면 꺼진다. (`--volumes` 는 쓰지 않는다: 결과 DB 가 지워짐)

## 문제가 생기면
| 증상 | 확인 |
|---|---|
| `FAILED missing llm.env` 등 | 2단계의 복사 명령을 다시 실행 |
| 시설 목록이 비어 있음 | `server-status.txt` 가 `READY` 인지 확인. 예열 중이면 기다린다 |
| 시뮬레이션이 바로 '실패' | 3단계 명령을 다시 실행(멈춘 기록 정리 포함) |
| 인터뷰·홍보 문구만 빠짐 | 인터넷(학교 와이파이) 연결 확인. 예측·결과 화면은 인터넷 없이도 나온다 |
| 컨테이너가 인증서 오류 | 학교망이 HTTPS 를 검사하는 경우. 학교 루트 인증서를 `private\ca-bundle.pem` 으로 두고 `compose.local-ca.yml` 을 만든다(데스크탑 `inst-1127` 의 파일 참고) |
