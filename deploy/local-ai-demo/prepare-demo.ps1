param([Parameter(Mandatory=$true)][string]$ArtifactDir,[Parameter(Mandatory=$true)][string]$ExpectedInventory,[Parameter(Mandatory=$true)][string]$PrivateDir,[int]$Port=18080)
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
& $dockerExe build -t cultureplus-demo-ai:3.2 (Join-Path $PSScriptRoot 'images/ai')
if($LASTEXITCODE -ne 0){throw 'AI environment image failed'}
& $dockerExe build -t cultureplus-demo-edge:local (Join-Path $PSScriptRoot 'images/edge')
if($LASTEXITCODE -ne 0){throw 'Gateway image failed'}
& $dockerExe run --rm --network none --read-only --cap-drop ALL --security-opt no-new-privileges --mount "type=bind,source=$artifacts,target=/ai,readonly" --mount "type=bind,source=$inventory,target=/evidence/inventory.json,readonly" --mount "type=bind,source=$PSScriptRoot/prepare.py,target=/prepare.py,readonly" --mount "type=bind,source=$privatePath,target=/private" cultureplus-demo-ai:3.2 python /prepare.py
if($LASTEXITCODE -ne 0){throw 'Artifact preparation failed; no server started'}
$instance=Get-Content -Raw (Join-Path $privatePath 'instance.json') | ConvertFrom-Json
[IO.File]::ReadAllText((Join-Path $privatePath 'http_password')) | & $dockerExe run --rm -i --network none --mount "type=bind,source=$privatePath,target=/secrets" cultureplus-demo-edge:local htpasswd -B -C 10 -i -c /secrets/htpasswd demo
if($LASTEXITCODE -ne 0){throw 'Authentication preparation failed'}
$lines=@("DEMO_INSTANCE_ID=$($instance.id)","DEMO_ARTIFACT_DIR=$($artifacts.Replace('\','/'))","DEMO_PRIVATE_DIR=$($privatePath.Replace('\','/'))","DEMO_HTTP_PORT=$Port")
[IO.File]::WriteAllLines((Join-Path $privatePath 'compose.env'),$lines,[Text.UTF8Encoding]::new($false))
Write-Output "Prepared isolated instance $($instance.id). Credentials remain in the private directory. No cloud transfer performed."
