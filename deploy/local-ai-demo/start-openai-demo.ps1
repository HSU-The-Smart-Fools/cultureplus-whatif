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
# Compose lets shell variables override --env-file values; a leftover one would silently select another image/secret.
foreach($name in 'DEMO_BACKEND_IMAGE','DEMO_OPENAI_SECRET_FILE','DEMO_OPENAI_MODEL','DEMO_INSTANCE_ID','DEMO_PRIVATE_DIR','DEMO_ARTIFACT_DIR','DEMO_HTTP_PORT'){
 if([Environment]::GetEnvironmentVariable($name)){throw "Unset $name in this shell first; the instance files define it."}}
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
 # Until the new image is built AND running, the record keeps describing the previous verified image (if any).
 # (A legacy record without image_id falls back to the image currently behind the per-instance tag.)
 $previousId=if($recordedId){$recordedId}else{$currentId};$previousJava=$prev.java_runtime;$previousSource=$prev.built_from
 if($previousId -and !$previousJava){$previousJava=Get-JavaRuntime $image}
 Write-OpenAiEnv $previousId $previousJava $previousSource
 # Keep the previous verified image tagged so a failed rebuild can return to it (and pruning cannot drop it).
 if($previousId){Invoke-Native $dockerExe @('tag',$previousId,"$image-previous") 'Could not keep the previous image'}
 # Only the backend is built; AI/edge images come from prepare-demo and are shared, so they are not rebuilt here.
 Invoke-Native $dockerExe ($compose+@('build','backend')) 'Backend image build failed (previous image, record and containers unchanged)'
 $recordedId=Get-ImageId $image
 if(!$recordedId){throw "Built image $image not found"}
}else{
 $java=if($prev.java_runtime){$prev.java_runtime}else{Get-JavaRuntime $image}
 Write-OpenAiEnv $recordedId $java $prev.built_from
 Write-Output "Reusing verified image $image ($recordedId; $java). No Gradle run, no image build."
}
function Get-RunningImage{([string](Invoke-Native $dockerExe @('inspect','--format','{{.Image}}',"cp-demo-$($instance.id)-backend-1") '' -AllowFailure|Select-Object -Last 1)).Trim()}
# Compose keeps an existing container when only the image behind the same tag changed, so the backend (only) is
# recreated whenever it does not run the verified image. DB/AI/relay containers and all volumes stay as they are.
function Start-Verified([string]$Expected){
 Invoke-Native $dockerExe ($compose+@('up','-d','--no-build','--pull','never','--wait','--wait-timeout','180')) 'OpenAI pilot startup failed; inspect only this isolated instance'
 if((Get-RunningImage) -ne $Expected){Invoke-Native $dockerExe ($compose+@('up','-d','--no-build','--pull','never','--no-deps','--force-recreate','--wait','--wait-timeout','180','backend')) 'Backend recreate failed'}
 $running=Get-RunningImage
 if($running -ne $Expected){throw "Backend runs $running, expected verified image $Expected"}
}
if($build){
 # The new image is recorded only after it is inspected, up and verified; any failure returns to the previous image.
 try{$java=Get-JavaRuntime $image;Start-Verified $recordedId;Write-OpenAiEnv $recordedId $java $source}
 catch{
  $failure=$_.Exception.Message
  if(!$previousId -or $previousId -eq $recordedId){throw "Rebuild failed: $failure"}
  Write-Output "Rebuild failed ($failure). Returning to previous verified image $previousId."
  Invoke-Native $dockerExe @('tag',$previousId,$image) 'Rollback tag failed'
  Write-OpenAiEnv $previousId $previousJava $previousSource
  try{Start-Verified $previousId}catch{throw "Rebuild failed and rollback did not start ($($_.Exception.Message)). Previous image stays tagged as $image-previous ($previousId)."}
  throw "Rebuild failed: $failure. Rolled back to previous verified image $previousId; the new image $recordedId is not recorded."
 }
}else{Start-Verified $recordedId}
Write-Output "Started instance $($instance.id): backend image $recordedId. Manage it with demo-ops.ps1 -PrivateDir <same dir>; start again with this script (add -Rebuild only to build a new image)."
