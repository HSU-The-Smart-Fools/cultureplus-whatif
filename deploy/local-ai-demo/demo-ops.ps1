param([Parameter(Mandatory=$true)][string]$PrivateDir,[ValidateSet('status','logs','restart-backend','stop')][string]$Action='status')
$ErrorActionPreference='Stop'
$dockerCommand=Get-Command docker -ErrorAction SilentlyContinue
$dockerExe=if($dockerCommand){$dockerCommand.Source}else{Join-Path $env:LOCALAPPDATA 'Programs/DockerDesktop/resources/bin/docker.exe'}
$privatePath=(Resolve-Path -LiteralPath $PrivateDir).Path
# Compose lets shell variables override --env-file values; a leftover one could address another instance's project.
foreach($name in 'DEMO_BACKEND_IMAGE','DEMO_OPENAI_SECRET_FILE','DEMO_OPENAI_MODEL','DEMO_INSTANCE_ID','DEMO_PRIVATE_DIR','DEMO_ARTIFACT_DIR','DEMO_HTTP_PORT'){
 if([Environment]::GetEnvironmentVariable($name)){throw "Unset $name in this shell first; the instance files define it."}}
$argsCompose=@('compose','--env-file',(Join-Path $privatePath 'compose.env'),'-f',(Join-Path $PSScriptRoot 'compose.yml'))
# An instance started with start-openai-demo.ps1 also owns openai-bridge/openai-egress; manage them together.
$openaiEnv=Join-Path $privatePath 'openai.env'
$openai=Test-Path -LiteralPath $openaiEnv
if($openai){$argsCompose=@('compose','--env-file',(Join-Path $privatePath 'compose.env'),'--env-file',$openaiEnv,'-f',(Join-Path $PSScriptRoot 'compose.yml'),'-f',(Join-Path $PSScriptRoot 'compose.openai.yml'))}
$logServices=@('backend','ai','gateway')+$(if($openai){@('openai-bridge','openai-egress')}else{@()})
# Windows PowerShell 5.1 turns docker's stderr progress into terminating errors when output is redirected;
# run docker with 'Continue' and judge only its exit code.
function Invoke-Native([string[]]$Arguments){
 $previous=$ErrorActionPreference;$ErrorActionPreference='Continue'
 try{& $dockerExe @Arguments 2>&1 | ForEach-Object {"$_"}}finally{$ErrorActionPreference=$previous}
 if($LASTEXITCODE -ne 0){throw 'Instance operation failed'}
}
switch($Action){
 'status'{Invoke-Native ($argsCompose+@('ps'))}
 'logs'{Invoke-Native ($argsCompose+@('logs','--tail','100')+$logServices)}
 'restart-backend'{Invoke-Native ($argsCompose+@('restart','backend'))}
 # Deliberately NEVER uses --volumes. --remove-orphans: containers of this same project only (e.g. the OpenAI relay
 # of an instance started before openai.env existed), which would otherwise keep running without the ai namespace.
 'stop'{Invoke-Native ($argsCompose+@('down','--timeout','30','--remove-orphans'))}
}
