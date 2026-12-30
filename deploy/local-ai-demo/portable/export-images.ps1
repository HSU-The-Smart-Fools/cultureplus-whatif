# Move the demo images to another PC without rebuilding (2026-11-29).
#   save (desktop):  powershell -ExecutionPolicy Bypass -File export-images.ps1 -Save -File E:\demo-images.tar [-DryRun]
#   load (laptop):   powershell -ExecutionPolicy Bypass -File export-images.ps1 -Load -File E:\demo-images.tar
# CPU images only (the laptop has no GPU): ai:3.2, backend:local, edge:local, postgres:16. About 5 GB.
param([switch]$Save, [switch]$Load, [Parameter(Mandatory = $true)][string]$File, [switch]$DryRun)
$images = @('cultureplus-demo-ai:3.2', 'cultureplus-demo-backend:local', 'cultureplus-demo-edge:local', 'postgres:16')
if ($Save -eq $Load) { Write-Output 'Use exactly one of -Save or -Load'; exit 2 }
if ($Save) {
  foreach ($i in $images) { docker image inspect $i *> $null; if ($LASTEXITCODE -ne 0) { Write-Output "missing image $i"; exit 1 } }
  $full = [IO.Path]::GetFullPath($File); $drive = Split-Path -Qualifier $full; $free = (Get-PSDrive ($drive.TrimEnd(':'))).Free
  Write-Output ("images: " + ($images -join ', ')); Write-Output ("target: $full  (free {0:N1} GB, need about 5.5 GB)" -f ($free / 1GB))
  if ($DryRun) { Write-Output 'DRY RUN: nothing written.'; exit 0 }
  if (Test-Path $full) { Write-Output 'target file already exists'; exit 1 }
  if ($free -lt 6GB) { Write-Output 'not enough free space'; exit 1 }
  docker save -o $full @images; if ($LASTEXITCODE -ne 0) { exit 1 }
  Write-Output ("saved {0:N2} GB -> $full" -f ((Get-Item $full).Length / 1GB))
} else {
  if (-not (Test-Path $File)) { Write-Output "no such file $File"; exit 1 }
  if ($DryRun) { Write-Output "DRY RUN: would load $File"; exit 0 }
  docker load -i $File; if ($LASTEXITCODE -ne 0) { exit 1 }
  foreach ($i in $images) { docker image inspect $i *> $null; Write-Output ("{0} {1}" -f $(if ($LASTEXITCODE -eq 0) { 'OK  ' } else { 'MISS' }), $i) }
}
