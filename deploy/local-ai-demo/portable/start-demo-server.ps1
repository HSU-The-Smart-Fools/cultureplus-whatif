# What-if Simulator local demo starter (shared by desktop server and laptop backup), 2026-11-29.
#
# Desktop (GPU, reachable over Tailscale):
#   powershell -ExecutionPolicy Bypass -File start-demo-server.ps1 -PrivateDir C:\Users\me\cp-demo\inst-1127 -Gpu -WebHost 0.0.0.0
# Laptop backup (CPU, local only):
#   powershell -ExecutionPolicy Bypass -File start-demo-server.ps1 -PrivateDir C:\whatif-demo\private
#
# Steps: wait for Docker -> restart the demo stack in a clean order -> wait for AI warmup -> one warm-up request to each
# AI server (no interview, no LLM cost) -> release failed runs that still hold the one-at-a-time gate -> auth relay
# (127.0.0.1 only) -> screen server (vite). Writes <PrivateDir>\server-status.txt = READY / FAILED and server.log.
param(
  [Parameter(Mandatory = $true)][string]$PrivateDir,
  [int]$RelayPort = 18091,
  [int]$WebPort = 5190,
  [string]$WebHost = '127.0.0.1',
  [switch]$Gpu,
  [int]$WarmupTimeoutSec = 900
)
$ErrorActionPreference = 'Continue'
$Deploy = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$Repo   = (Resolve-Path (Join-Path $Deploy '..\..')).Path
$Front  = Join-Path $Repo 'frontend'
$Priv   = (Resolve-Path $PrivateDir).Path
$Log    = Join-Path $Priv 'server.log'
$Status = Join-Path $Priv 'server-status.txt'
function Log($m) { "$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')  $m" | Out-File -FilePath $Log -Append -Encoding utf8 }
function SetStatus($s) { "$s  $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')" | Out-File -FilePath $Status -Encoding utf8 }
function PortBusy($p) { [bool](Get-NetTCPConnection -LocalPort $p -State Listen -ErrorAction SilentlyContinue) }
function Fail($m) { Log $m; SetStatus "FAILED $m"; Write-Output "FAILED: $m (see $Log)"; exit 1 }

SetStatus 'STARTING'
Log "=== start (gpu=$Gpu web=${WebHost}:$WebPort relay=$RelayPort) ==="
$inst = Get-Content -Raw (Join-Path $Priv 'instance.json') | ConvertFrom-Json
$envLines = Get-Content (Join-Path $Priv 'compose.env')
$gwPort = (($envLines | Where-Object { $_ -like 'DEMO_HTTP_PORT=*' }) -replace 'DEMO_HTTP_PORT=', '').Trim()
$proj = "cp-demo-$($inst.id)"
foreach ($f in @('llm.env', 'llm-egress.env', 'http_password', 'policy.json', 'inventory.json')) { if (-not (Test-Path (Join-Path $Priv $f))) { Fail "missing $f in private dir" } }

# 1) Docker engine (Docker Desktop is started if needed)
if (-not (Get-Process 'Docker Desktop' -ErrorAction SilentlyContinue)) { $dd = 'C:\Program Files\Docker\Docker\Docker Desktop.exe'; if (Test-Path $dd) { Start-Process $dd; Log 'Docker Desktop launched' } }
$ok = $false
for ($i = 0; $i -lt 90; $i++) { docker version --format '{{.Server.Version}}' 2>$null | Out-Null; if ($LASTEXITCODE -eq 0) { $ok = $true; break }; Start-Sleep -Seconds 5 }
if (-not $ok) { Fail 'Docker engine not ready after 7.5 min' }
Log 'Docker engine ready'

# 2) Clean restart (auto-restarted containers can attach to a stale shared network namespace)
$files = @('-f', 'compose.yml', '-f', 'compose.llm-egress.yml', '-f', 'compose.llm-egress-ai.yml', '-f', 'compose.adopted-demo.yml')
$ca = Join-Path $Priv 'compose.local-ca.yml'; if (Test-Path $ca) { $files += @('-f', $ca); Log 'using private CA overlay' }
if ($Gpu) { $files += @('-f', 'compose.gpu.yml') }
$dc = @('compose', '--env-file', (Join-Path $Priv 'compose.env'), '--env-file', (Join-Path $Priv 'llm-egress.env')) + $files
Push-Location $Deploy
& docker @dc down --timeout 30 --remove-orphans 2>&1 | Out-File -FilePath $Log -Append -Encoding utf8
& docker @dc up -d --no-build --pull never --wait --wait-timeout 600 2>&1 | Out-File -FilePath $Log -Append -Encoding utf8
$upCode = $LASTEXITCODE
Pop-Location
if ($upCode -ne 0) { Fail 'docker compose up failed' }
Log 'stack up'

# 3) Wait for model warmup on both AI servers ("serving on" is printed only after warmup; CPU can take several minutes)
foreach ($c in @("$proj-ai-1", "$proj-interview-ai-1")) {
  $ok = $false
  for ($i = 0; $i -lt [math]::Ceiling($WarmupTimeoutSec / 5); $i++) { if ((docker logs $c 2>&1 | Select-String -SimpleMatch 'serving on' -Quiet)) { $ok = $true; break }; Start-Sleep -Seconds 5 }
  if (-not $ok) { Fail "$c warmup not finished" }
  Log "$c serving"
}

# 4) One real prediction request to the AI server (8000) so the first user request is not the slow one.
#    The interview server (8001) runs in interview-only role and preloads its panel at startup; a /simulate there would start TabPFN again.
$py = "import urllib.request,json,time`nb=open('/ai/examples/request_adopted_SAC.json','rb').read()`nfor p in (8000,):`n  t=time.time()`n  try:`n    r=urllib.request.urlopen(urllib.request.Request(f'http://127.0.0.1:{p}/simulate',data=b,headers={'Content-Type':'application/json'}),timeout=600)`n    print(p,json.loads(r.read()).get('status'),round(time.time()-t,1))`n  except Exception as e: print(p,'ERR',e)"
docker exec "$proj-ai-1" python -c $py 2>&1 | Out-File -FilePath $Log -Append -Encoding utf8
Log 'warm-up requests done'

# 5) Release FAILED runs still marked SENT/UNCERTAIN (they block every later run with AI_UNAVAILABLE)
Get-Content (Join-Path $PSScriptRoot 'unstick.sql') -Raw | docker exec -i "$proj-db-1" sh -c "cat > /tmp/unstick.sql && PGPASSWORD=`$(cat /run/secrets/db_password) psql -h 127.0.0.1 -U cp_demo -d $($inst.db) -At -f /tmp/unstick.sql" 2>&1 | Out-File -FilePath $Log -Append -Encoding utf8

# 5b) Keep releasing stuck runs while the demo is up (a single AI timeout would otherwise block every later run).
#     One watcher per private dir; it only touches runs that already FAILED and exits when the DB container is gone.
$watch = Join-Path $PSScriptRoot 'unstick-watch.ps1'
$pidFile = Join-Path $Priv 'unstick-watch.pid'
$running = $false
if (Test-Path $pidFile) { $old = Get-Content $pidFile -ErrorAction SilentlyContinue; if ($old -and (Get-Process -Id $old -ErrorAction SilentlyContinue)) { $running = $true } }
if (-not $running) {
  $w = Start-Process powershell -WindowStyle Hidden -PassThru -ArgumentList '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', "`"$watch`"", '-Database', $inst.db, '-Container', "$proj-db-1", '-Sql', "`"$(Join-Path $PSScriptRoot 'unstick.sql')`"", '-Log', "`"$Log`""
  $w.Id | Out-File -FilePath $pidFile -Encoding ascii
  Log "unstick watcher started (pid $($w.Id))"
} else { Log 'unstick watcher already running' }

# 6) Auth relay (127.0.0.1 only) and screen server
if (-not (PortBusy $RelayPort)) {
  Start-Process -WindowStyle Hidden cmd -ArgumentList '/c', "node `"$PSScriptRoot\authproxy.cjs`" `"$Priv`" $RelayPort $gwPort > `"$Priv\authproxy.log`" 2>&1"
  Log "auth relay started on 127.0.0.1:$RelayPort -> $gwPort"
} else { Log "auth relay port $RelayPort already in use (kept)" }
if (-not (Test-Path (Join-Path $Front 'node_modules'))) { Log 'node_modules missing -> npm ci'; Push-Location $Front; npm ci 2>&1 | Out-File -FilePath $Log -Append -Encoding utf8; Pop-Location }
if (-not (PortBusy $WebPort)) {
  # process env overrides frontend/.env, so desktop and laptop can share one .env
  $cmd = "set VITE_USE_MOCK=false&& set VITE_API_BASE=&& set VITE_DEV_PROXY_TARGET=http://127.0.0.1:$RelayPort&& cd /d `"$Front`" && npx vite --port $WebPort --strictPort --host $WebHost > `"$Priv\vite.log`" 2>&1"
  Start-Process -WindowStyle Hidden cmd -ArgumentList '/c', $cmd
  Log "screen server started on ${WebHost}:$WebPort"
} else { Log "screen port $WebPort already in use (kept)" }

# 7) End-to-end check through screen server -> relay -> gateway -> backend
$ok = $false
for ($i = 0; $i -lt 45; $i++) { try { if ((Invoke-WebRequest -UseBasicParsing -TimeoutSec 5 "http://127.0.0.1:$WebPort/api/v1/facilities").StatusCode -eq 200) { $ok = $true; break } } catch {}; Start-Sleep -Seconds 2 }
if ($ok) { SetStatus 'READY'; Log '=== READY ==='; Write-Output "READY: open http://127.0.0.1:$WebPort" } else { Fail 'end-to-end check failed' }
