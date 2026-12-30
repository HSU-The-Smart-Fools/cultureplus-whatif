# Release FAILED runs that still hold the one-at-a-time gate (SENT/UNCERTAIN), every 60 s (2026-11-29).
# Started by start-demo-server.ps1. Only rows whose status is already FAILED are changed. Exits when the DB container is gone.
param([Parameter(Mandatory = $true)][string]$Database, [Parameter(Mandatory = $true)][string]$Container,
      [Parameter(Mandatory = $true)][string]$Sql, [string]$Log = '', [int]$IntervalSec = 60)
$sqlText = Get-Content $Sql -Raw
$missing = 0
while ($true) {
  Start-Sleep -Seconds $IntervalSec
  $state = docker inspect -f '{{.State.Running}}' $Container 2>$null
  if ($state -ne 'true') { $missing++; if ($missing -ge 10) { break }; continue }
  $missing = 0
  $out = $sqlText | docker exec -i $Container sh -c "cat > /tmp/unstick.sql && PGPASSWORD=`$(cat /run/secrets/db_password) psql -h 127.0.0.1 -U cp_demo -d $Database -At -f /tmp/unstick.sql" 2>&1
  if ($Log -and ($out -match 'UPDATE [1-9]')) { "$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')  watcher released stuck run(s): $out" | Out-File -FilePath $Log -Append -Encoding utf8 }
}
