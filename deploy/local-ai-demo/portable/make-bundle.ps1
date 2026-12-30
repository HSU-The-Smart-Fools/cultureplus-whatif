# Build the laptop backup bundle on the desktop (2026-11-29). Run with -DryRun first: it only lists what would be copied.
#
#   powershell -ExecutionPolicy Bypass -File make-bundle.ps1 -OutDir E:\whatif-bundle -PrivateDir C:\Users\me\cp-demo\inst-1127 -DryRun
#   powershell -ExecutionPolicy Bypass -File make-bundle.ps1 -OutDir E:\whatif-bundle -PrivateDir C:\Users\me\cp-demo\inst-1127
#
# Bundle layout (copy the whole OutDir to the laptop with a personal USB drive; it contains API keys and LG aggregates):
#   cultureplus-whatif\        project folder incl. git-ignored LG aggregates, model checkpoint, frontend\node_modules
#   images\demo-images.tar      docker save of the CPU images (ai:3.2, backend:local, edge:local, postgres:16)
#   seed\llm.env                API keys (OpenAI / Gemini / Naver) - never commit, never upload
#   seed\verified-inventory.json   trusted file hashes for prepare-demo.ps1
#   LAPTOP_SETUP.md             step-by-step guide (copied from this folder)
param(
  [Parameter(Mandatory = $true)][string]$OutDir,
  [Parameter(Mandatory = $true)][string]$PrivateDir,
  [string]$Inventory = '',
  [switch]$DryRun
)
$ErrorActionPreference = 'Stop'
$Deploy = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$Repo = (Resolve-Path (Join-Path $Deploy '..\..')).Path
$Priv = (Resolve-Path $PrivateDir).Path
if (-not $Inventory) { $Inventory = Join-Path $Priv 'inventory.json' }
$images = @('cultureplus-demo-ai:3.2', 'cultureplus-demo-backend:local', 'cultureplus-demo-edge:local', 'postgres:16')
$excludeDirs = @('.gradle', 'build', 'dist', 'adopted_label_cache', 'naver_cache', 'similar_llm_cache', 'strategy_llm_cache', 'interview_cache', 'logs', 'reports', '__pycache__', '.pytest_cache')
$must = @('ai\prototype\assets\data\lgu_adopted_tabpfn_v2_ft.ckpt', 'ai\prototype\assets\data\lgu_adopted_context.parquet', 'ai\prototype\assets\data\lgu_adopted_profile.parquet',
  'ai\prototype\assets\data\lgu_fst_joint.parquet', 'ai\prototype\assets\data\lgu_monthly.parquet', 'ai\prototype\assets\data\lgu_catchment.parquet', 'ai\prototype\assets\data\lgu_dow.parquet',
  'ai\prototype\assets\data\lgu_timeslot.parquet', 'frontend\node_modules', 'frontend\.env')

Write-Output '== checks'
$missing = @()
foreach ($m in $must) { if (-not (Test-Path (Join-Path $Repo $m))) { $missing += $m } }
foreach ($f in @('llm.env', 'http_password')) { if (-not (Test-Path (Join-Path $Priv $f))) { $missing += "private\$f" } }
if (-not (Test-Path $Inventory)) { $missing += 'inventory' }
foreach ($img in $images) { docker image inspect $img *> $null; if ($LASTEXITCODE -ne 0) { $missing += "image $img" } }
if ($missing) { Write-Output ('MISSING: ' + ($missing -join ', ')); exit 1 }
$keys = (Get-Content (Join-Path $Priv 'llm.env')) | ForEach-Object { ($_ -split '=', 2)[0] } | Where-Object { $_ -and -not $_.StartsWith('#') }
Write-Output ("keys in llm.env (names only): " + ($keys -join ', ') + "  -> bundle copies only OPENAI/GEMINI/NAVER")

$repoBytes = (Get-ChildItem $Repo -Recurse -File -Force -ErrorAction SilentlyContinue | Where-Object {
    $rel = $_.FullName.Substring($Repo.Length); -not ($excludeDirs | Where-Object { $rel -match "\\$([regex]::Escape($_))\\" }) } | Measure-Object Length -Sum).Sum
$imgBytes = 0
foreach ($line in (docker image ls --format '{{.Repository}}:{{.Tag}} {{.Size}}')) {
  $n, $sz = $line -split ' ', 2
  if ($images -contains $n -and $sz -match '([\d.]+)\s*([KMG]B)') { $imgBytes += [double]$Matches[1] * @{KB = 1KB; MB = 1MB; GB = 1GB }[$Matches[2]] }
}
Write-Output ("project folder ~{0:N2} GB, images ~{1:N2} GB (uncompressed estimate)" -f ($repoBytes / 1GB), ($imgBytes / 1GB))
$drive = (Split-Path -Qualifier ([IO.Path]::GetFullPath($OutDir))); $free = (Get-PSDrive ($drive.TrimEnd(':'))).Free
Write-Output ("free space on {0} : {1:N1} GB" -f $drive, ($free / 1GB))
if ($DryRun) { Write-Output 'DRY RUN: nothing copied.'; exit 0 }
if ($free -lt ($repoBytes + $imgBytes) * 1.1) { Write-Output 'Not enough free space on target drive.'; exit 1 }
if (Test-Path $OutDir) { throw "OutDir already exists: $OutDir (use a new folder)" }

New-Item -ItemType Directory -Path $OutDir, "$OutDir\images", "$OutDir\seed" | Out-Null
Write-Output '== copying project folder'
robocopy $Repo "$OutDir\cultureplus-whatif" /E /NFL /NDL /NJH /NJS /NP /XD $excludeDirs | Out-Null
if ($LASTEXITCODE -ge 8) { throw 'robocopy failed' }
Write-Output '== saving images (several minutes)'
docker save -o "$OutDir\images\demo-images.tar" @images
if ($LASTEXITCODE -ne 0) { throw 'docker save failed' }
# only the keys the demo still uses (case images are off: KOPIS / Seoul / e-museum keys are not copied)
$need = @('OPENAI_API_KEY', 'GEMINI_API_KEY', 'NAVER_CLIENT_ID', 'NAVER_CLIENT_SECRET')
Get-Content (Join-Path $Priv 'llm.env') | Where-Object { $need -contains (($_ -split '=', 2)[0]).Trim() } | Set-Content -Encoding ascii "$OutDir\seed\llm.env"
Copy-Item $Inventory "$OutDir\seed\verified-inventory.json"
Copy-Item (Join-Path $PSScriptRoot 'LAPTOP_SETUP.md') "$OutDir\LAPTOP_SETUP.md"
Write-Output "DONE: $OutDir  (move it with a personal USB drive only)"
