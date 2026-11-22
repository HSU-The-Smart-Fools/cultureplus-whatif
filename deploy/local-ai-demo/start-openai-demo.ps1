param(
 [Parameter(Mandatory=$true)][string]$PrivateDir,
 # Required on the first start; later starts reuse the path recorded in <PrivateDir>/openai.env.
 [string]$SecretFile,
 [ValidateSet('','gpt-6-luna','gpt-6.1-terra')][string]$Model='',
 # Build a NEW backend image on purpose. Without it, a later start reuses the recorded, verified image as-is.
 [switch]$Rebuild
)
$ErrorActionPreference='Stop'
$repo=(Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$privatePath=(Resolve-Path -LiteralPath $PrivateDir).Path
if(!(Test-Path -LiteralPath (Join-Path $privatePath 'instance.json'))){throw 'Prepare a new isolated demo instance first'}
$instance=Get-Content -Raw (Join-Path $privatePath 'instance.json') | ConvertFrom-Json
$dockerCommand=Get-Command docker -ErrorAction SilentlyContinue
$dockerExe=if($dockerCommand){$dockerCommand.Source}else{Join-Path $env:LOCALAPPDATA 'Programs/DockerDesktop/resources/bin/docker.exe'}

# Windows PowerShell 5.1 turns a native program's stderr into terminating errors when the caller redirects output
# (e.g. *> log). Docker/Gradle write progress to stderr, so run them with 'Continue' and judge only the exit code.
function Invoke-Native([string]$Exe,[string[]]$Arguments,[string]$Failure,[switch]$AllowFailure){
 $previous=$ErrorActionPreference;$ErrorActionPreference='Continue'
 try{& $Exe @Arguments 2>&1 | ForEach-Object {"$_"}}finally{$ErrorActionPreference=$previous}
 if($LASTEXITCODE -ne 0 -and !$AllowFailure){throw $Failure}
}
function Get-ImageId([string]$Name){
 $id=Invoke-Native $dockerExe @('image','inspect','--format','{{.Id}}',$Name) '' -AllowFailure
 if($LASTEXITCODE -ne 0){return $null};return ([string]($id|Select-Object -Last 1)).Trim()
}
function Get-JavaRuntime([string]$Name){
 return ([string](Invoke-Native $dockerExe @('run','--rm','--network','none','--entrypoint','java',$Name,'-version') 'Java version check failed' | Select-String 'Runtime Environment' | Select-Object -First 1)).Trim()
}

# Previous settings: KEY=value lines plus '# key=value' records (image_id, java_runtime, built_from).
$openaiEnv=Join-Path $privatePath 'openai.env'
$prev=@{}
# Written as UTF-8 below; Windows PowerShell 5.1 would otherwise read it as the ANSI code page and garble non-ASCII paths.
if(Test-Path -LiteralPath $openaiEnv){foreach($line in Get-Content -LiteralPath $openaiEnv -Encoding UTF8){if($line -match '^#\s*([a-z_]+)=(.*)$'){$prev[$Matches[1]]=$Matches[2]}elseif($line -match '^([A-Z_]+)=(.*)$'){$prev[$Matches[1]]=$Matches[2]}}}
if(!$SecretFile){if($prev.DEMO_OPENAI_SECRET_FILE){$SecretFile=$prev.DEMO_OPENAI_SECRET_FILE}else{throw 'SecretFile is required on the first start'}}
if(!(Test-Path -LiteralPath $SecretFile -PathType Leaf)){throw 'Secret file not found (path recorded in openai.env or given with -SecretFile)'}
$secretPath=(Resolve-Path -LiteralPath $SecretFile).Path
if($secretPath.StartsWith($repo+[IO.Path]::DirectorySeparatorChar,[StringComparison]::OrdinalIgnoreCase)){throw 'Secret must stay outside the repository'}
if(!$Model){$Model=if($prev.DEMO_OPENAI_MODEL){$prev.DEMO_OPENAI_MODEL}else{'gpt-6-luna'}}
if(@('gpt-6-luna','gpt-6.1-terra') -notcontains $Model){throw 'Unsupported model'}

# Instance-specific tag: building never moves a tag another instance (e.g. an older pilot) uses.
$image="cultureplus-demo-backend:openai-$($instance.id)"
$currentId=Get-ImageId $image
$recordedId=$prev.image_id
if(!$recordedId -and $currentId -and !$Rebuild){
 # Instance started by an earlier version of this script: adopt its existing per-instance image instead of rebuilding.
 $recordedId=$currentId;Write-Output "Adopting existing image $image ($currentId) as the verified image."
}
$build=$Rebuild -or !$recordedId
if(!$build -and $currentId -ne $recordedId){
 throw "Verified image $image is missing or was replaced (recorded $recordedId, found $currentId). Use -Rebuild to build and verify a new image on purpose."
}
$compose=@('compose','--env-file',(Join-Path $privatePath 'compose.env'),'--env-file',$openaiEnv,'-f',(Join-Path $PSScriptRoot 'compose.yml'),'-f',(Join-Path $PSScriptRoot 'compose.openai.yml'))
function Write-OpenAiEnv([string]$ImageId,[string]$Java,[string]$Source){
 # Paths and names only; the key itself stays in the secret file. demo-ops reads this file to manage the same services.
 $lines=@('# OpenAI interview overlay settings for start-openai-demo/demo-ops. No secret values.',"# image_id=$ImageId","# java_runtime=$Java","# built_from=$Source",
  "DEMO_OPENAI_SECRET_FILE=$($secretPath.Replace('\','/'))","DEMO_OPENAI_MODEL=$Model","DEMO_BACKEND_IMAGE=$image")
 [IO.File]::WriteAllLines($openaiEnv,$lines,[Text.UTF8Encoding]::new($false))
}

if($build){
 # Fresh distribution from the current checkout; a leftover build/local-demo is never packaged as this source.
 $oldJava=$env:JAVA_HOME
 if(!$env:JAVA_HOME){$env:JAVA_HOME=Join-Path $env:USERPROFILE '.jdks/openjdk-21.0.2'}
 Push-Location (Join-Path $repo 'backend')
 try{Invoke-Native (Join-Path (Get-Location) 'gradlew.bat') @(':app:localDemoDistribution','--no-daemon') 'Demo compilation failed'}finally{Pop-Location;$env:JAVA_HOME=$oldJava}
 $source='unknown'
 if(Get-Command git -ErrorAction SilentlyContinue){$source=([string](Invoke-Native 'git' @('-C',$repo,'rev-parse','HEAD') 'git failed'|Select-Object -Last 1)).Trim()
  if(Invoke-Native 'git' @('-C',$repo,'status','--porcelain','--','backend','deploy') 'git failed'){$source+='-dirty'}}
 Write-OpenAiEnv '' '' $source
 # Only the backend is built; AI/edge images come from prepare-demo and are shared, so they are not rebuilt here.
 Invoke-Native $dockerExe ($compose+@('build','backend')) 'Backend image build failed'
 $recordedId=Get-ImageId $image
 if(!$recordedId){throw "Built image $image not found"}
 Write-OpenAiEnv $recordedId (Get-JavaRuntime $image) $source
}else{
 $java=if($prev.java_runtime){$prev.java_runtime}else{Get-JavaRuntime $image}
 Write-OpenAiEnv $recordedId $java $prev.built_from
 Write-Output "Reusing verified image $image ($recordedId; $java). No Gradle run, no image build."
}
Invoke-Native $dockerExe ($compose+@('up','-d','--no-build','--pull','never','--wait','--wait-timeout','180')) 'OpenAI pilot startup failed; inspect only this isolated instance'
# Compose keeps an existing container when only the image behind the same tag changed; after a build, swap the backend
# (only) onto the new image. DB/AI/relay containers and all volumes stay as they are.
if($build){Invoke-Native $dockerExe ($compose+@('up','-d','--no-build','--pull','never','--no-deps','--force-recreate','--wait','--wait-timeout','180','backend')) 'Backend recreate failed'}
$running=([string](Invoke-Native $dockerExe @('inspect','--format','{{.Image}}',"cp-demo-$($instance.id)-backend-1") 'Backend container not found'|Select-Object -Last 1)).Trim()
if($running -ne $recordedId){throw "Backend runs $running, expected verified image $recordedId"}
Write-Output "Started instance $($instance.id): backend image $recordedId. Manage it with demo-ops.ps1 -PrivateDir <same dir>; start again with this script (add -Rebuild only to build a new image)."
