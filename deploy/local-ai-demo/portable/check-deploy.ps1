# Read-only pre-demo check (2026-11-29). Changes nothing. Run on the PC that will run the demo (desktop or laptop).
#   powershell -ExecutionPolicy Bypass -File check-deploy.ps1 -Inventory C:\whatif-demo\seed\verified-inventory.json [-PrivateDir C:\whatif-demo\private]
# Prints OK / FAIL per item and exits 1 if anything required is missing.
param([Parameter(Mandatory = $true)][string]$Inventory, [string]$PrivateDir = '', [switch]$Gpu)
$Deploy = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$Repo = (Resolve-Path (Join-Path $Deploy '..\..')).Path
$Ai = Join-Path $Repo 'ai\prototype'
$fail = 0
function Item($ok, $name, $detail = '') { if ($ok) { Write-Output "OK    $name $detail" } else { Write-Output "FAIL  $name $detail"; $script:fail++ } }
function Sha($p) { (Get-FileHash -Algorithm SHA256 -LiteralPath $p).Hash.ToLowerInvariant() }

# 1) files kept outside git (LG aggregates + fine-tuned model): present and identical to the trusted inventory
$inv = Get-Content -Raw -Encoding utf8 $Inventory | ConvertFrom-Json
$offGit = @('lgu_adopted_tabpfn_v2_ft.ckpt', 'lgu_adopted_context.parquet', 'lgu_adopted_profile.parquet', 'lgu_fst_joint.parquet',
  'lgu_monthly.parquet', 'lgu_catchment.parquet', 'lgu_dow.parquet', 'lgu_timeslot.parquet')
foreach ($n in $offGit) {
  $p = Join-Path $Ai "assets\data\$n"; $e = $inv.files | Where-Object { $_.path -like "*/$n" } | Select-Object -First 1
  if (-not (Test-Path $p)) { Item $false "off-git file $n" '(missing: copy from the secure transfer)' }
  elseif ($e -and (Sha $p) -ne $e.sha256) { Item $false "off-git file $n" '(different from inventory)' }
  else { Item $true "off-git file $n" }
}
# 2) every inventory file (code, data, model) matches -> prepare-demo.ps1 will accept it
$bad = @(); foreach ($f in $inv.files) { $p = Join-Path $Repo ($f.path -replace '/', '\'); if (-not (Test-Path $p) -or (Sha $p) -ne $f.sha256) { $bad += $f.path } }
Item ($bad.Count -eq 0) "inventory $($inv.files.Count) files" $(if ($bad) { '(mismatch: ' + (($bad | Select-Object -First 3) -join ', ') + ')' })

# 3) Docker and images
docker version --format '{{.Server.Version}}' *> $null; $dockerOk = ($LASTEXITCODE -eq 0); Item $dockerOk 'Docker engine running'
if ($dockerOk) {
  $imgs = @('cultureplus-demo-ai:3.2', 'cultureplus-demo-backend:local', 'cultureplus-demo-edge:local', 'postgres:16'); if ($Gpu) { $imgs += 'cultureplus-demo-ai:3.2-gpu' }
  foreach ($i in $imgs) { docker image inspect $i *> $null; Item ($LASTEXITCODE -eq 0) "image $i" }
  $ncpu = [int](docker info --format '{{.NCPU}}'); $memGb = [math]::Round([int64](docker info --format '{{.MemTotal}}') / 1GB, 1)
  Item ($ncpu -ge 4) "Docker CPUs $ncpu" '(AI server is limited to 4 CPUs; fewer CPUs -> it will not start)'
  Item ($memGb -ge 6) "Docker memory ${memGb}GB" '(demo uses about 3GB with the interview-only server)'
}
# 4) screen server prerequisites
$node = Get-Command node -ErrorAction SilentlyContinue; Item ([bool]$node) 'Node.js' $(if ($node) { (node -v) })
Item (Test-Path (Join-Path $Repo 'frontend\node_modules\vite\dist')) 'frontend node_modules' '(else: cd frontend; npm ci)'
Item (Test-Path (Join-Path $Repo 'frontend\.env')) 'frontend\.env' '(else copy deploy\local-ai-demo\portable\frontend.env.example)'
# 5) private instance (after prepare-demo.ps1)
if ($PrivateDir) {
  foreach ($f in @('instance.json', 'compose.env', 'policy.json', 'inventory.json', 'http_password', 'htpasswd', 'llm.env', 'llm-egress.env')) { Item (Test-Path (Join-Path $PrivateDir $f)) "private $f" }
  $kf = Join-Path $PrivateDir 'llm.env'
  if (Test-Path $kf) { $names = Get-Content $kf | ForEach-Object { ($_ -split '=', 2)[0].Trim() }; foreach ($k in @('OPENAI_API_KEY', 'GEMINI_API_KEY', 'NAVER_CLIENT_ID', 'NAVER_CLIENT_SECRET')) { Item ($names -contains $k) "key $k (name only)" } }
  $ce = Get-Content (Join-Path $PrivateDir 'compose.env') -ErrorAction SilentlyContinue
  foreach ($k in @('DEMO_ALLOW_PAST=true', 'WHATIF_LG_INSIGHTS_PUBLIC_RELEASE=true')) { Item ($ce -contains $k) "setting $k" }
}
# 6) ports free (unless the demo is already running)
foreach ($p in 18090, 18091, 5190) { $c = Get-NetTCPConnection -LocalPort $p -State Listen -ErrorAction SilentlyContinue; Write-Output ("INFO  port $p " + $(if ($c) { 'in use (fine if the demo is already running)' } else { 'free' })) }
Write-Output $(if ($fail) { "RESULT: $fail item(s) need attention" } else { 'RESULT: ready' })
exit [int]($fail -gt 0)
