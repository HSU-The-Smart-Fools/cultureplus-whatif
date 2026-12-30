param([Parameter(Mandatory=$true)][string]$ArtifactDir,[Parameter(Mandatory=$true)][string]$ExpectedInventory,[Parameter(Mandatory=$true)][string]$PrivateDir,[int]$Port=18080,
  # 2026-11-29 adopted demo options (all optional; defaults keep old behavior): skip image build (use loaded images), input window start, allow past dates, LG public, AI timeout
  [switch]$SkipBuild,[string]$WindowFirst='',[switch]$AllowPast,[switch]$LgPublic,[int]$AiTimeoutMs=0)
$ErrorActionPreference='Stop'
$dockerCommand=Get-Command docker -ErrorAction SilentlyContinue
$dockerExe=if($dockerCommand){$dockerCommand.Source}else{Join-Path $env:LOCALAPPDATA 'Programs/DockerDesktop/resources/bin/docker.exe'}
$repo=(Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$privatePath=[IO.Path]::GetFullPath($PrivateDir)
if($privatePath.StartsWith($repo+[IO.Path]::DirectorySeparatorChar,[StringComparison]::OrdinalIgnoreCase)){throw 'Private material must stay outside the repository'}
if(Test-Path -LiteralPath $privatePath){throw 'Use a new private directory; existing instance is preserved'}
New-Item -ItemType Directory -Path $privatePath | Out-Null
$artifacts=(Resolve-Path -LiteralPath $ArtifactDir).Path
$inventory=(Resolve-Path -LiteralPath $ExpectedInventory).Path
if(-not $SkipBuild){
& $dockerExe build -t cultureplus-demo-ai:3.2 (Join-Path $PSScriptRoot 'images/ai')
if($LASTEXITCODE -ne 0){throw 'AI environment image failed'}
& $dockerExe build -t cultureplus-demo-edge:local (Join-Path $PSScriptRoot 'images/edge')
if($LASTEXITCODE -ne 0){throw 'Gateway image failed'}
}
& $dockerExe run --rm --network none --read-only --cap-drop ALL --security-opt no-new-privileges --mount "type=bind,source=$artifacts,target=/ai,readonly" --mount "type=bind,source=$inventory,target=/evidence/inventory.json,readonly" --mount "type=bind,source=$PSScriptRoot/prepare.py,target=/prepare.py,readonly" --mount "type=bind,source=$privatePath,target=/private" cultureplus-demo-ai:3.2 python /prepare.py --window-first "$WindowFirst"
if($LASTEXITCODE -ne 0){throw 'Artifact preparation failed; no server started'}
$instance=Get-Content -Raw (Join-Path $privatePath 'instance.json') | ConvertFrom-Json
# 2026-11-29: read the password inside the container (PowerShell 5.1 pipes add CR/LF, which made the stored hash differ from http_password)
& $dockerExe run --rm --network none --mount "type=bind,source=$privatePath,target=/secrets" --entrypoint sh cultureplus-demo-edge:local -c 'htpasswd -B -C 10 -b -c /secrets/htpasswd demo $(tr -cd ''A-Za-z0-9_-'' < /secrets/http_password)'
if($LASTEXITCODE -ne 0){throw 'Authentication preparation failed'}
$lines=@("DEMO_INSTANCE_ID=$($instance.id)","DEMO_ARTIFACT_DIR=$($artifacts.Replace('\','/'))","DEMO_PRIVATE_DIR=$($privatePath.Replace('\','/'))","DEMO_HTTP_PORT=$Port")
if($AllowPast){$lines+='DEMO_ALLOW_PAST=true'}
if($LgPublic){$lines+='WHATIF_LG_INSIGHTS_PUBLIC_RELEASE=true'}
if($AiTimeoutMs -gt 0){$lines+="DEMO_AI_TIMEOUT_MS=$AiTimeoutMs"}
[IO.File]::WriteAllLines((Join-Path $privatePath 'compose.env'),$lines,[Text.UTF8Encoding]::new($false))
Write-Output "Prepared isolated instance $($instance.id). Credentials remain in the private directory. No cloud transfer performed."
