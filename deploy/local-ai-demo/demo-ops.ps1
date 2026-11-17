param([Parameter(Mandatory=$true)][string]$PrivateDir,[ValidateSet('status','logs','restart-backend','stop')][string]$Action='status')
$ErrorActionPreference='Stop'
$dockerCommand=Get-Command docker -ErrorAction SilentlyContinue
$dockerExe=if($dockerCommand){$dockerCommand.Source}else{Join-Path $env:LOCALAPPDATA 'Programs/DockerDesktop/resources/bin/docker.exe'}
$privatePath=(Resolve-Path -LiteralPath $PrivateDir).Path
$argsCompose=@('compose','--env-file',(Join-Path $privatePath 'compose.env'),'-f',(Join-Path $PSScriptRoot 'compose.yml'))
switch($Action){
 'status'{& $dockerExe @argsCompose ps}
 'logs'{& $dockerExe @argsCompose logs --tail 100 backend ai gateway}
 'restart-backend'{& $dockerExe @argsCompose restart backend}
 'stop'{& $dockerExe @argsCompose down --timeout 30} # Deliberately NEVER uses --volumes.
}
if($LASTEXITCODE -ne 0){throw 'Instance operation failed'}
