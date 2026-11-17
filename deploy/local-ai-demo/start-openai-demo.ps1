param(
 [Parameter(Mandatory=$true)][string]$PrivateDir,
 [Parameter(Mandatory=$true)][string]$SecretFile,
 [ValidateSet('gpt-6-luna','gpt-6.1-terra')][string]$Model='gpt-6-luna'
)
$ErrorActionPreference='Stop'
$repo=(Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$privatePath=(Resolve-Path -LiteralPath $PrivateDir).Path
$secretPath=(Resolve-Path -LiteralPath $SecretFile).Path
if($secretPath.StartsWith($repo+[IO.Path]::DirectorySeparatorChar,[StringComparison]::OrdinalIgnoreCase)){throw 'Secret must stay outside the repository'}
if(!(Test-Path -LiteralPath (Join-Path $privatePath 'instance.json'))){throw 'Prepare a new isolated demo instance first'}
if(!(Test-Path -LiteralPath (Join-Path $repo 'backend/backend2/app/build/local-demo/Dockerfile.backend'))){throw 'Build :app:localDemoDistribution first'}
$dockerCommand=Get-Command docker -ErrorAction SilentlyContinue
$dockerExe=if($dockerCommand){$dockerCommand.Source}else{Join-Path $env:LOCALAPPDATA 'Programs/DockerDesktop/resources/bin/docker.exe'}
$oldSecret=$env:DEMO_OPENAI_SECRET_FILE;$oldModel=$env:DEMO_OPENAI_MODEL
try {
 $env:DEMO_OPENAI_SECRET_FILE=$secretPath.Replace('\','/');$env:DEMO_OPENAI_MODEL=$Model
 & $dockerExe compose --env-file (Join-Path $privatePath 'compose.env') -f (Join-Path $PSScriptRoot 'compose.yml') -f (Join-Path $PSScriptRoot 'compose.openai.yml') up -d --build --wait --wait-timeout 180
 if($LASTEXITCODE -ne 0){throw 'OpenAI pilot startup failed; inspect only this isolated instance'}
} finally {$env:DEMO_OPENAI_SECRET_FILE=$oldSecret;$env:DEMO_OPENAI_MODEL=$oldModel}
