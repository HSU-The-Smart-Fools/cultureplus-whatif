<#
.SYNOPSIS
    Automated tests for the Backend2 DB migration drafts (V{yyyyMMddHHmm}__b2_*.sql).

.DESCRIPTION
    Starts a throwaway PostgreSQL 16 container (unique name, --network none, no published
    ports, tmpfs data, no volumes, trust auth inside the container only), then:
      - B2-only DBs (t_main, t_conc): applies the three B2 draft migrations in version order
      - integration DB (t_integ): applies the B1 migrations (read-only from the wiring module) and the
        B2 drafts together in Flyway version order, checks file-name versions and that no FK crosses B1/B2
      - schema / constraint tests            (sql/10_main_tests.sql, B2-only DB)
      - worker claim / lease / retry tests
      - state transition and result atomicity tests
      - two-session concurrency tests        (SKIP LOCKED claim, same Idempotency-Key race)
      - terminal guard and gate-synchronized races on t_race (sql/30~39): lease expiry and re-claim,
        optimistic-lock commit/rollback, concurrent DRAFT seal, completion vs late worker vs second result writer.
        A holder session keeps its row locks while waiting on an advisory lock held by a gate session; each contender
        is released only after pg_stat_activity shows it waiting on the expected lock, then the gate is terminated.
        Sessions use lock_timeout 30 s; the runner waits at most $WaitTimeoutSec s for a lock wait.
    The container is always removed, including on errors and Ctrl+C.
    Exit code is 0 only when every expected test ran and passed.
    This runs SQL with psql; it is not a Flyway engine run.

    Existing containers, volumes and local development databases are never touched.
    C1..C5 are tested as agreed between B1 and B2 before CONTRACT 1.3.1, not as a confirmed contract.

.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File deploy\backend2\db-drafts\tests\run-db-tests.ps1
#>
[CmdletBinding()]
param(
    [string]$Image = 'postgres:16-alpine',
    [int]$ReadyTimeoutSec = 90,
    [int]$HoldSeconds = 5
)

Set-StrictMode -Version 2.0
$ErrorActionPreference = 'Stop'

# Expected number of PASS/FAIL lines. A mismatch means a test was skipped or silently dropped.
$ExpectedMigrationTests = 3          # B2-only apply
$ExpectedB1Migrations = 2
$ExpectedIntegrationTests = $ExpectedB1Migrations + 3 + 2   # B1+B2 apply, version-name check, no B1/B2 FK
$ExpectedMainTests = 89
$ExpectedConcurrencyTests = 4
# Gate-synchronized races (t_race): terminal guard SQL 12 + lease 5 + version commit 3 + version rollback 3
#   + seal 4 (1 from SQL) + finish 5 (1 from SQL) + final-state SQL 8
$ExpectedRaceTests = 12 + 5 + 3 + 3 + 4 + 5 + 8
$ExpectedTotal = $ExpectedMigrationTests + $ExpectedIntegrationTests + $ExpectedMainTests + $ExpectedConcurrencyTests + $ExpectedRaceTests
$WaitTimeoutSec = 20   # max wait for a session to reach a lock wait / hold point

$TestsDir = $PSScriptRoot
$DraftsDir = Split-Path -Parent $TestsDir
$RepoRoot = Split-Path -Parent (Split-Path -Parent (Split-Path -Parent $DraftsDir))
$B1Dir = Join-Path $RepoRoot 'backend\backend1\wiring\src\main\resources\db\migration\b1'
$Migrations = @('V202610150136__b2_create_plan.sql', 'V202610150137__b2_create_simulation.sql',
                'V202610150138__b2_create_simulation_result.sql')
$B2Tables = @('plan', 'simulation', 'simulation_result')
$VersionPattern = '^V(\d{12})__(b1|b2)_[a-z0-9_]+\.sql$'
$Container = 'cp-b2-dbtest-' + [guid]::NewGuid().ToString('N').Substring(0, 12)
$ContainerLabel = 'cultureplus.backend2.dbtest=true'

$script:PassCount = 0
$script:FailCount = 0
$script:BackgroundProcesses = @()
$script:TempFiles = @()

function Write-Result([bool]$Ok, [string]$Text) {
    if ($Ok) {
        $script:PassCount++
        Write-Host ('PASS | ' + $Text) -ForegroundColor Green
    } else {
        $script:FailCount++
        Write-Host ('FAIL | ' + $Text) -ForegroundColor Red
    }
}

function Invoke-Docker {
    param(
        [Parameter(Mandatory = $true)][string[]]$DockerArgs,
        [switch]$AllowFailure,
        [switch]$Quiet
    )
    # PowerShell 5.1 turns redirected native stderr into errors; relax only while discarding it.
    $previous = $ErrorActionPreference
    try {
        if ($Quiet) {
            $ErrorActionPreference = 'Continue'
            $out = & docker @DockerArgs 2>$null
        } else {
            $out = & docker @DockerArgs
        }
        $code = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $previous
    }
    if ($null -eq $out) { $out = @() }
    if (-not $AllowFailure -and $code -ne 0) {
        throw ('docker ' + $DockerArgs[0] + ' failed with exit code ' + $code)
    }
    return [pscustomobject]@{ Output = @($out); ExitCode = $code }
}

function Get-PsqlArgs([string]$Db, [string]$AppName) {
    $list = @('exec')
    if ($AppName) { $list += @('-e', "PGAPPNAME=$AppName") }
    $list += @($Container, 'psql', '-X', '-q', '-t', '-A', '-v', 'ON_ERROR_STOP=1',
               '-h', '127.0.0.1', '-U', 'postgres', '-d', $Db)
    return ,$list
}

function Invoke-Psql {
    param(
        [Parameter(Mandatory = $true)][string]$Database,
        [Parameter(Mandatory = $true)][string[]]$PsqlArgs,
        [string]$AppName,
        [switch]$AllowFailure,
        [switch]$Quiet
    )
    $dockerArgs = (Get-PsqlArgs $Database $AppName) + $PsqlArgs
    return Invoke-Docker -DockerArgs $dockerArgs -AllowFailure:$AllowFailure -Quiet:$Quiet
}

# Prints section headers and PASS/FAIL lines produced by the SQL helpers; returns how many verdicts were seen.
function Read-Verdicts([object[]]$Lines) {
    $count = 0
    foreach ($line in $Lines) {
        if ($null -eq $line) { continue }
        $text = [string]$line
        if ($text -match '^## ') {
            Write-Host $text -ForegroundColor Cyan
        } elseif ($text -match '^PASS \| (.*)$') {
            Write-Result $true $Matches[1]; $count++
        } elseif ($text -match '^FAIL \| (.*)$') {
            Write-Result $false $Matches[1]; $count++
        }
    }
    return $count
}

function Start-PsqlBackground([string]$Db, [string]$AppName, [string[]]$PsqlArgs) {
    $outFile = [System.IO.Path]::GetTempFileName()
    $errFile = [System.IO.Path]::GetTempFileName()
    $script:TempFiles += @($outFile, $errFile)
    $argList = (Get-PsqlArgs $Db $AppName) + $PsqlArgs
    $process = Start-Process -FilePath 'docker' -ArgumentList $argList -NoNewWindow -PassThru `
        -RedirectStandardOutput $outFile -RedirectStandardError $errFile
    $null = $process.Handle   # keeps ExitCode available after exit (PowerShell 5.1)
    $script:BackgroundProcesses += $process
    return [pscustomobject]@{ Process = $process; OutFile = $outFile; ErrFile = $errFile }
}

function Complete-PsqlBackground($Job, [int]$TimeoutSec = 60) {
    if (-not $Job.Process.WaitForExit($TimeoutSec * 1000)) {
        throw "background psql session did not finish within $TimeoutSec s"
    }
    $Job.Process.WaitForExit()
    $lines = @(Get-Content -LiteralPath $Job.OutFile -Encoding UTF8)
    $errors = @(Get-Content -LiteralPath $Job.ErrFile -Encoding UTF8)
    foreach ($e in $errors) { if ($e) { Write-Host ('  [session stderr] ' + $e) -ForegroundColor Yellow } }
    return [pscustomobject]@{ ExitCode = $Job.Process.ExitCode; Output = $lines }
}

function Wait-SessionHolding([string]$Db, [string]$AppName, [int]$TimeoutSec = 20) {
    $query = "select count(*) from pg_stat_activity where application_name = '$AppName' and state = 'active' and query like '%pg_sleep%'"
    $deadline = (Get-Date).AddSeconds($TimeoutSec)
    while ((Get-Date) -lt $deadline) {
        $r = Invoke-Psql -Database $Db -PsqlArgs @('-c', $query) -AllowFailure -Quiet
        if ($r.ExitCode -eq 0 -and ($r.Output -contains '1')) { return }
        Start-Sleep -Milliseconds 200
    }
    throw "session $AppName did not reach its hold point within $TimeoutSec s"
}

# True once the session is waiting on a heavyweight lock (row/transaction/advisory) while running a matching statement.
function Wait-SessionLockWait([string]$Db, [string]$AppName, [string]$Like) {
    $query = "select count(*) from pg_stat_activity where application_name = '$AppName' and wait_event_type = 'Lock' and query like '$Like'"
    $deadline = (Get-Date).AddSeconds($WaitTimeoutSec)
    while ((Get-Date) -lt $deadline) {
        $r = Invoke-Psql -Database $Db -PsqlArgs @('-c', $query) -AllowFailure -Quiet
        if ($r.ExitCode -eq 0 -and ($r.Output -contains '1')) { return $true }
        Start-Sleep -Milliseconds 100
    }
    Write-Host "  session $AppName did not reach a lock wait on '$Like' within $WaitTimeoutSec s" -ForegroundColor Red
    return $false
}

# Gate: a session holding advisory lock $Key. Holders wait on it; the runner releases it by terminating the gate session.
function Start-Gate([string]$Db, [string]$App, [int]$Key) {
    $job = Start-PsqlBackground $Db $App @('-v', "gate=$Key", '-f', '/drafts/tests/sql/30_gate.sql')
    Wait-SessionHolding $Db $App $WaitTimeoutSec
    return [pscustomobject]@{ App = $App; Job = $job }
}

function Stop-Gate([string]$Db, $Gate) {
    $null = Invoke-Psql -Database $Db -PsqlArgs @('-c', "select pg_terminate_backend(pid) from pg_stat_activity where application_name = '$($Gate.App)'")
    if (-not $Gate.Job.Process.WaitForExit(30000)) { throw "gate session $($Gate.App) did not exit" }
}

# 'R|key|value' lines printed by the race scripts.
function Get-RValues([object[]]$Lines) {
    $map = @{}
    foreach ($line in $Lines) {
        if ($null -ne $line -and ([string]$line) -match '^R\|([^|]+)\|(.*)$') { $map[$Matches[1]] = $Matches[2] }
    }
    return $map
}

# B. Two workers read the same version 7; X updates first and holds the row until the gate opens, then ends with $EndTx.
function Invoke-VersionRace([string]$Sid, [int]$GateKey, [string]$EndTx, [string]$ExpectY) {
    $sql = '/drafts/tests/sql/33_version_update.sql'
    $gate = Start-Gate 't_race' ('race_v_gate_' + $Sid) $GateKey
    $x = Start-PsqlBackground 't_race' ('race_v_x_' + $Sid) @('-v', "sid=$Sid", '-v', 'who=x', '-v', 'ver=7', '-v', 'prog=40',
        '-v', 'hold=true', '-v', "gate=$GateKey", '-v', "endtx=$EndTx", '-f', $sql)
    $xHolding = Wait-SessionLockWait 't_race' ('race_v_x_' + $Sid) '%pg_advisory_lock%'
    $y = Start-PsqlBackground 't_race' ('race_v_y_' + $Sid) @('-v', "sid=$Sid", '-v', 'who=y', '-v', 'ver=7', '-v', 'prog=55',
        '-v', 'hold=false', '-v', 'gate=0', '-v', 'endtx=COMMIT', '-f', $sql)
    $yBlocked = Wait-SessionLockWait 't_race' ('race_v_y_' + $Sid) '%UPDATE simulation%'
    Stop-Gate 't_race' $gate
    $xr = Complete-PsqlBackground $x
    $yr = Complete-PsqlBackground $y
    $rx = Get-RValues $xr.Output
    $ry = Get-RValues $yr.Output
    Write-Result ($xHolding -and ($xr.ExitCode -eq 0) -and ($rx['x'] -eq '1')) ("B ${Sid}: worker X updates with version 7 (" + $rx['x'] + " row) and holds the row, then $EndTx")
    Write-Result $yBlocked ("B ${Sid}: worker Y with the same version 7 waits on X's row lock")
    Write-Result (($yr.ExitCode -eq 0) -and ($ry['y'] -eq $ExpectY)) ("B ${Sid}: worker Y after X $EndTx updates " + $ry['y'] + " rows (expected $ExpectY)")
}

$exitCode = 1
$previousEncoding = $null
try {
    try {
        $previousEncoding = [Console]::OutputEncoding
        [Console]::OutputEncoding = [System.Text.Encoding]::UTF8   # psql output (Korean labels) is UTF-8
    } catch {
        $previousEncoding = $null
    }

    Write-Host 'Backend2 DB draft migration tests'
    Write-Host ('  drafts    : ' + $DraftsDir)
    Write-Host ('  image     : ' + $Image)
    Write-Host ('  container : ' + $Container + ' (--network none, no ports, tmpfs, removed afterwards)')

    foreach ($m in $Migrations) {
        if (-not (Test-Path -LiteralPath (Join-Path $DraftsDir $m))) { throw "migration file not found: $m" }
    }
    if (-not (Test-Path -LiteralPath $B1Dir)) { throw "B1 migration directory not found: $B1Dir" }
    $B1Migrations = @(Get-ChildItem -LiteralPath $B1Dir -Filter '*.sql' | Sort-Object Name | ForEach-Object { $_.Name })
    Write-Host ('  b1 (ro)   : ' + $B1Dir + ' -> ' + ($B1Migrations -join ', '))
    $null = Invoke-Docker -DockerArgs @('version', '--format', '{{.Server.Version}}')

    $imageCheck = Invoke-Docker -DockerArgs @('image', 'inspect', '--format', '{{.Id}}', $Image) -AllowFailure -Quiet
    if ($imageCheck.ExitCode -ne 0) {
        Write-Host "Pulling $Image ..."
        $null = Invoke-Docker -DockerArgs @('pull', $Image)
    }

    $null = Invoke-Docker -DockerArgs @('run', '-d', '--rm', '--name', $Container, '--label', $ContainerLabel,
        '--network', 'none', '--tmpfs', '/var/lib/postgresql/data',
        '-e', 'POSTGRES_HOST_AUTH_METHOD=trust',
        '-v', ($DraftsDir + ':/drafts:ro'), '-v', ($B1Dir + ':/b1:ro'), $Image)

    # TCP inside the container only answers after the image's init phase has finished.
    $deadline = (Get-Date).AddSeconds($ReadyTimeoutSec)
    $ready = $false
    while ((Get-Date) -lt $deadline) {
        $probe = Invoke-Psql -Database 'postgres' -PsqlArgs @('-c', 'select 1') -AllowFailure -Quiet
        if ($probe.ExitCode -eq 0) { $ready = $true; break }
        Start-Sleep -Seconds 1
    }
    if (-not $ready) { throw "PostgreSQL was not ready within $ReadyTimeoutSec s" }
    $version = Invoke-Psql -Database 'postgres' -PsqlArgs @('-c', 'show server_version')
    Write-Host ('  server    : PostgreSQL ' + ($version.Output -join ''))

    Write-Host '## migrations (B2 only)' -ForegroundColor Cyan
    foreach ($db in @('t_main', 't_conc', 't_race')) {
        $null = Invoke-Psql -Database 'postgres' -PsqlArgs @('-c', "create database $db")
        foreach ($m in $Migrations) {
            $applied = Invoke-Psql -Database $db -PsqlArgs @('-f', "/drafts/$m") -AllowFailure
            if ($db -eq 't_main') { Write-Result ($applied.ExitCode -eq 0) "apply $m" }
            if ($applied.ExitCode -ne 0) { throw "migration $m failed on $db" }
        }
        $null = Invoke-Psql -Database $db -PsqlArgs @('-f', '/drafts/tests/sql/00_helpers.sql')
    }

    # Integration: B1 + B2 in Flyway version order (psql, not the Flyway engine)
    Write-Host '## integration (B1 + B2, version order)' -ForegroundColor Cyan
    $all = @()
    foreach ($m in $B1Migrations) { $all += [pscustomobject]@{ Name = $m; Path = "/b1/$m" } }
    foreach ($m in $Migrations) { $all += [pscustomobject]@{ Name = $m; Path = "/drafts/$m" } }
    $namesOk = $B1Migrations.Count -eq $ExpectedB1Migrations
    $versions = @{}
    foreach ($f in $all) {
        if ($f.Name -match $VersionPattern) {
            if ($versions.ContainsKey($Matches[1])) { $namesOk = $false }
            $versions[$Matches[1]] = $Matches[2]
            $f | Add-Member -NotePropertyName Version -NotePropertyValue ([long]$Matches[1])
            $f | Add-Member -NotePropertyName Owner -NotePropertyValue $Matches[2]
        } else {
            $namesOk = $false
            $f | Add-Member -NotePropertyName Version -NotePropertyValue ([long]0)
            $f | Add-Member -NotePropertyName Owner -NotePropertyValue '?'
        }
    }
    $ordered = @($all | Sort-Object Version)
    $b1Max = ($all | Where-Object { $_.Owner -eq 'b1' } | Measure-Object -Property Version -Maximum).Maximum
    $b2Min = ($all | Where-Object { $_.Owner -eq 'b2' } | Measure-Object -Property Version -Minimum).Minimum
    $namesOk = $namesOk -and ($null -ne $b1Max) -and ($null -ne $b2Min) -and ($b2Min -gt $b1Max)
    Write-Result $namesOk ('file names V{yyyyMMddHHmm}__{b1|b2}_*, unique versions, B1 count ' + $B1Migrations.Count +
        ', every B2 version > last B1: order ' + (($ordered | ForEach-Object { $_.Version }) -join ' < '))
    $null = Invoke-Psql -Database 'postgres' -PsqlArgs @('-c', 'create database t_integ')
    foreach ($f in $ordered) {
        $applied = Invoke-Psql -Database 't_integ' -PsqlArgs @('-f', $f.Path) -AllowFailure
        Write-Result ($applied.ExitCode -eq 0) ('integration apply ' + $f.Name)
        if ($applied.ExitCode -ne 0) { throw "migration $($f.Name) failed on t_integ" }
    }
    $b2List = "'" + ($B2Tables -join "','") + "'"
    $fkQuery = "select count(*) from pg_constraint c join pg_class a on a.oid = c.conrelid join pg_class b on b.oid = c.confrelid " +
               "where c.contype = 'f' and ((a.relname in ($b2List)) <> (b.relname in ($b2List)))"
    $fk = Invoke-Psql -Database 't_integ' -PsqlArgs @('-c', $fkQuery)
    $tables = Invoke-Psql -Database 't_integ' -PsqlArgs @('-c', "select string_agg(tablename, ',' order by tablename) from pg_tables where schemaname = 'public'")
    Write-Result ($fk.Output -contains '0') ('no FK between B1 and B2 tables (cross FK count ' + ($fk.Output -join '') + '; tables ' + ($tables.Output -join '') + ')')

    # Single-session tests
    $main = Invoke-Psql -Database 't_main' -PsqlArgs @('-f', '/drafts/tests/sql/10_main_tests.sql') -AllowFailure
    $mainCount = Read-Verdicts $main.Output
    if ($main.ExitCode -ne 0) {
        Write-Result $false ("main test script aborted by an unexpected SQL error (psql exit " + $main.ExitCode + ")")
    }
    if ($mainCount -ne $ExpectedMainTests) {
        Write-Host "  main tests reported $mainCount verdicts, expected $ExpectedMainTests" -ForegroundColor Red
    }

    # Two-session concurrency tests
    Write-Host '## 9. concurrency (two sessions)' -ForegroundColor Cyan
    $null = Invoke-Psql -Database 't_conc' -PsqlArgs @('-f', '/drafts/tests/sql/20_concurrency_setup.sql')

    $holder = Start-PsqlBackground 't_conc' 'b2test_claim_a' @('-v', "hold_seconds=$HoldSeconds", '-f', '/drafts/tests/sql/21_claim_session.sql')
    Wait-SessionHolding 't_conc' 'b2test_claim_a'
    $watch = [System.Diagnostics.Stopwatch]::StartNew()
    $second = Invoke-Psql -Database 't_conc' -AppName 'b2test_claim_b' -PsqlArgs @('-v', 'hold_seconds=0', '-f', '/drafts/tests/sql/21_claim_session.sql') -AllowFailure
    $watch.Stop()
    $first = Complete-PsqlBackground $holder
    $claimA = @($first.Output | Where-Object { $_ -like 'CLAIMED|*' })
    $claimB = @($second.Output | Where-Object { $_ -like 'CLAIMED|*' })
    $claimOk = ($first.ExitCode -eq 0) -and ($second.ExitCode -eq 0) -and ($claimA.Count -eq 1) -and ($claimB.Count -eq 1) -and ($claimA[0] -ne $claimB[0])
    Write-Result $claimOk ('concurrent claim (FOR UPDATE SKIP LOCKED) gives different jobs: A=' + ($claimA -join ',') + ' B=' + ($claimB -join ','))
    $notBlocked = ($second.ExitCode -eq 0) -and ($watch.Elapsed.TotalSeconds -lt ($HoldSeconds - 1))
    Write-Result $notBlocked ('second worker is not blocked by the first lock (' + [math]::Round($watch.Elapsed.TotalSeconds, 2) + ' s < ' + ($HoldSeconds - 1) + ' s)')

    $inserter = Start-PsqlBackground 't_conc' 'b2test_insert_a' @('-v', "hold_seconds=$HoldSeconds", '-f', '/drafts/tests/sql/22_insert_hold_session.sql')
    Wait-SessionHolding 't_conc' 'b2test_insert_a'
    $race = Invoke-Psql -Database 't_conc' -AppName 'b2test_insert_b' -PsqlArgs @('-f', '/drafts/tests/sql/23_insert_race_session.sql') -AllowFailure
    $inserted = Complete-PsqlBackground $inserter
    $raceCount = Read-Verdicts $race.Output
    if ($race.ExitCode -ne 0 -or $raceCount -ne 1) {
        Write-Result $false ('race session did not report exactly one verdict (psql exit ' + $race.ExitCode + ')')
    }
    $rows = Invoke-Psql -Database 't_conc' -PsqlArgs @('-c', "select count(*) from simulation where idempotency_key = 'race_key_0001'")
    Write-Result (($inserted.ExitCode -eq 0) -and ($rows.Output -contains '1')) 'concurrent same Idempotency-Key: exactly one row committed'

    # Terminal guard (single session) and gate-synchronized races on t_race.
    # A contender is released only after pg_stat_activity shows it waiting on the expected lock (no sleep-based timing).
    $null = Invoke-Psql -Database 't_race' -PsqlArgs @('-f', '/drafts/tests/sql/31_race_setup.sql')
    $guard = Invoke-Psql -Database 't_race' -PsqlArgs @('-f', '/drafts/tests/sql/38_terminal_guard.sql') -AllowFailure
    $null = Read-Verdicts $guard.Output
    if ($guard.ExitCode -ne 0) { Write-Result $false ('terminal guard script aborted (psql exit ' + $guard.ExitCode + ')') }

    Write-Host '## 11. races (separate sessions, gate-synchronized)' -ForegroundColor Cyan
    $claimSql = '/drafts/tests/sql/32_claim.sql'

    # A. worker A claims, its lease expires, worker B re-claims and holds; C skips; late A (old version) waits, then 0 rows.
    $a1 = Invoke-Psql -Database 't_race' -AppName 'race_a_claim' -PsqlArgs @('-v', 'sid=RL1', '-v', 'who=a_claim', '-v', 'hold=false', '-v', 'gate=0', '-f', $claimSql) -AllowFailure
    $ra = Get-RValues $a1.Output
    Write-Result (($a1.ExitCode -eq 0) -and ($ra['a_claim'] -eq '1')) ('A: worker A claims RL1, version 0 -> ' + $ra['a_claim'])
    # lease expiry is reproduced by moving lease_until into the past (no 30 s wait)
    $null = Invoke-Psql -Database 't_race' -PsqlArgs @('-c', "update simulation set lease_until = now() - interval '1 second' where simulation_id = 'RL1'")
    $gate = Start-Gate 't_race' 'race_a_gate' 4201
    $b = Start-PsqlBackground 't_race' 'race_a_claim_b' @('-v', 'sid=RL1', '-v', 'who=b_claim', '-v', 'hold=true', '-v', 'gate=4201', '-f', $claimSql)
    $bHolding = Wait-SessionLockWait 't_race' 'race_a_claim_b' '%pg_advisory_lock%'
    $watchC = [System.Diagnostics.Stopwatch]::StartNew()
    $c = Invoke-Psql -Database 't_race' -AppName 'race_a_claim_c' -PsqlArgs @('-v', 'sid=RL1', '-v', 'who=c_claim', '-v', 'hold=false', '-v', 'gate=0', '-f', $claimSql) -AllowFailure
    $watchC.Stop()
    $rc = Get-RValues $c.Output
    Write-Result ($bHolding -and ($c.ExitCode -eq 0) -and ($rc['c_claim'] -eq 'none') -and ($watchC.Elapsed.TotalSeconds -lt 5)) `
        ('A: while B holds RL1, worker C claim (SKIP LOCKED) gets ' + $rc['c_claim'] + ' without blocking (' + [math]::Round($watchC.Elapsed.TotalSeconds, 2) + ' s)')
    $late = Start-PsqlBackground 't_race' 'race_a_late' @('-v', 'sid=RL1', '-v', 'who=a_late', '-v', 'ver=1', '-v', 'prog=10',
        '-v', 'hold=false', '-v', 'gate=0', '-v', 'endtx=COMMIT', '-f', '/drafts/tests/sql/33_version_update.sql')
    $lateBlocked = Wait-SessionLockWait 't_race' 'race_a_late' '%UPDATE simulation%'
    Write-Result $lateBlocked 'A: late worker A (old version 1) waits on the row lock held by B'
    Stop-Gate 't_race' $gate
    $bRes = Complete-PsqlBackground $b
    $lateRes = Complete-PsqlBackground $late
    $rb = Get-RValues $bRes.Output
    $rl = Get-RValues $lateRes.Output
    Write-Result (($bRes.ExitCode -eq 0) -and ($rb['b_claim'] -eq '2')) ('A: worker B re-claims the expired lease, new version ' + $rb['b_claim'])
    Write-Result (($lateRes.ExitCode -eq 0) -and ($rl['a_late'] -eq '0')) ('A: late worker A update with version 1 after B commits: ' + $rl['a_late'] + ' rows')

    # B. optimistic locking: same version read by X and Y. X commits -> Y 0 rows. X rolls back -> Y 1 row.
    Invoke-VersionRace 'OV1' 4202 'COMMIT' '0'
    Invoke-VersionRace 'OV2' 4203 'ROLLBACK' '1'

    # C. two P06 requests seal the same DRAFT plan.
    $gate = Start-Gate 't_race' 'race_c_gate' 4204
    $p = Start-PsqlBackground 't_race' 'race_c_p' @('-v', 'who=seal_p', '-v', 'sid=SIM_P', '-v', 'key=seal_key_P001',
        '-v', 'hold=true', '-v', 'gate=4204', '-f', '/drafts/tests/sql/34_seal.sql')
    $pHolding = Wait-SessionLockWait 't_race' 'race_c_p' '%pg_advisory_lock%'
    $q = Start-PsqlBackground 't_race' 'race_c_q' @('-v', 'who=seal_q', '-v', 'sid=SIM_Q', '-v', 'key=seal_key_Q001',
        '-v', 'hold=false', '-v', 'gate=0', '-f', '/drafts/tests/sql/34_seal.sql')
    $qBlocked = Wait-SessionLockWait 't_race' 'race_c_q' '%UPDATE plan%'
    Stop-Gate 't_race' $gate
    $pRes = Complete-PsqlBackground $p
    $qRes = Complete-PsqlBackground $q
    $rp = Get-RValues $pRes.Output
    $rq = Get-RValues $qRes.Output
    Write-Result ($pHolding -and ($pRes.ExitCode -eq 0) -and ($rp['seal_p'] -eq '1')) ('C: first P06 seals DRAFT PD_R (' + $rp['seal_p'] + ' row) and accepts SIM_P, holding the plan row')
    Write-Result $qBlocked 'C: second P06 waits on the plan row lock'
    Write-Result (($qRes.ExitCode -eq 0) -and ($rq['seal_q'] -eq '0')) ('C: second P06 conditional seal after the first commits: ' + $rq['seal_q'] + ' rows')
    if ((Read-Verdicts $qRes.Output) -ne 1) { Write-Result $false 'C: second P06 session did not report its plan_id UNIQUE verdict' }

    # D. completion vs late worker vs second result writer on TD_R (version 5).
    $gate = Start-Gate 't_race' 'race_d_gate' 4205
    $f = Start-PsqlBackground 't_race' 'race_d_finish' @('-v', 'gate=4205', '-f', '/drafts/tests/sql/35_finish.sql')
    $fHolding = Wait-SessionLockWait 't_race' 'race_d_finish' '%pg_advisory_lock%'
    $l = Start-PsqlBackground 't_race' 'race_d_late' @('-f', '/drafts/tests/sql/36_late_fail.sql')
    $lBlocked = Wait-SessionLockWait 't_race' 'race_d_late' '%UPDATE simulation%'
    $s = Start-PsqlBackground 't_race' 'race_d_second' @('-f', '/drafts/tests/sql/37_second_finish.sql')
    $sBlocked = Wait-SessionLockWait 't_race' 'race_d_second' '%INSERT INTO simulation_result%'
    Stop-Gate 't_race' $gate
    $fRes = Complete-PsqlBackground $f
    $lRes = Complete-PsqlBackground $l
    $sRes = Complete-PsqlBackground $s
    $rf = Get-RValues $fRes.Output
    $rlf = Get-RValues $lRes.Output
    Write-Result ($fHolding -and ($fRes.ExitCode -eq 0) -and ($rf['finish'] -eq '1')) ('D: finishing worker saves the result and sets COMPLETED+DONE (' + $rf['finish'] + ' row) in one transaction')
    Write-Result $lBlocked 'D: late worker (FAILED attempt, version 5) waits on the simulation row lock'
    Write-Result $sBlocked 'D: second result writer waits on the simulation_result primary key'
    Write-Result (($lRes.ExitCode -eq 0) -and ($rlf['late_fail'] -eq '0')) ('D: late worker after COMPLETED commits: ' + $rlf['late_fail'] + ' rows (terminal state not overwritten)')
    if ((Read-Verdicts $sRes.Output) -ne 1 -or $sRes.ExitCode -ne 0) { Write-Result $false 'D: second result writer did not report exactly one verdict' }

    $final = Invoke-Psql -Database 't_race' -PsqlArgs @('-f', '/drafts/tests/sql/39_race_final.sql') -AllowFailure
    $null = Read-Verdicts $final.Output
    if ($final.ExitCode -ne 0) { Write-Result $false ('race final-state script aborted (psql exit ' + $final.ExitCode + ')') }

    $total = $script:PassCount + $script:FailCount
    Write-Host ''
    Write-Host ("Summary: {0} passed, {1} failed, {2} verdicts (expected {3})" -f $script:PassCount, $script:FailCount, $total, $ExpectedTotal)
    if ($script:FailCount -eq 0 -and $script:PassCount -eq $ExpectedTotal) {
        $exitCode = 0
        Write-Host 'RESULT: SUCCESS' -ForegroundColor Green
    } else {
        Write-Host 'RESULT: FAILURE' -ForegroundColor Red
    }
} catch {
    Write-Host ('ERROR: ' + $_.Exception.Message) -ForegroundColor Red
    Write-Host ('  at line ' + $_.InvocationInfo.ScriptLineNumber + ': ' + $_.InvocationInfo.Line.Trim()) -ForegroundColor Red
    Write-Host 'RESULT: FAILURE' -ForegroundColor Red
    $exitCode = 1
} finally {
    foreach ($p in $script:BackgroundProcesses) {
        try { if (-not $p.HasExited) { $p.Kill() } } catch { }
    }
    $null = Invoke-Docker -DockerArgs @('rm', '-f', $Container) -AllowFailure -Quiet
    $left = Invoke-Docker -DockerArgs @('ps', '-a', '-q', '--filter', ('name=^' + $Container + '$')) -AllowFailure -Quiet
    if (@($left.Output | Where-Object { $_ }).Count -eq 0) {
        Write-Host ('cleanup: test container ' + $Container + ' removed')
    } else {
        Write-Host ('cleanup: WARNING test container ' + $Container + ' still exists') -ForegroundColor Red
        $exitCode = 1
    }
    foreach ($f in $script:TempFiles) { Remove-Item -LiteralPath $f -Force -ErrorAction SilentlyContinue }
    if ($null -ne $previousEncoding) {
        try { [Console]::OutputEncoding = $previousEncoding } catch { }
    }
}
exit $exitCode
