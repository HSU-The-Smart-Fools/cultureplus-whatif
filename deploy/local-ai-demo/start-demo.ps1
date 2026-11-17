param([Parameter(Mandatory=$true)][string]$PrivateDir,[switch]$Build)
$ErrorActionPreference='Stop'
$dockerCommand=Get-Command docker -ErrorAction SilentlyContinue
$dockerExe=if($dockerCommand){$dockerCommand.Source}else{Join-Path $env:LOCALAPPDATA 'Programs/DockerDesktop/resources/bin/docker.exe'}
$privatePath=(Resolve-Path -LiteralPath $PrivateDir).Path
if($Build){
 $backend=(Resolve-Path (Join-Path $PSScriptRoot '../../backend')).Path
 if(!$env:JAVA_HOME){$env:JAVA_HOME=Join-Path $env:USERPROFILE '.jdks/openjdk-21.0.2'}
 Push-Location $backend
 try{& ./gradlew.bat :app:localDemoDistribution --no-daemon;if($LASTEXITCODE -ne 0){throw 'Demo compilation failed'}}finally{Pop-Location}
}
& $dockerExe compose --env-file (Join-Path $privatePath 'compose.env') -f (Join-Path $PSScriptRoot 'compose.yml') up -d --build --wait --wait-timeout 180
if($LASTEXITCODE -ne 0){throw 'Demo startup failed; inspect only this instance logs'}
