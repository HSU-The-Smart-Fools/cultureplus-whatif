<#
.SYNOPSIS
    Automated tests for the Backend2 DB migration drafts (V2_01..V2_03).

.DESCRIPTION
    Starts a throwaway PostgreSQL 17 container (unique name, --network none, no published
    ports, tmpfs data, no volumes, trust auth inside the container only), applies the three
    draft migrations in order, then runs:
      - schema / constraint tests            (sql/10_main_tests.sql)
      - worker claim / lease / retry tests
      - state transition and result atomicity tests
      - two-session concurrency tests        (SKIP LOCKED claim, same Idempotency-Key race)
    The container is always removed, including on errors and Ctrl+C.
    Exit code is 0 only when every expected test ran and passed.

    The local development database (deploy/local, container "cultureplus-postgres") is never touched.
    C1..C4 behaviour is tested as the current draft (temporary team proposal), not as a confirmed contract.

.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File deploy\backend2\db-drafts\tests\run-db-tests.ps1
#>
[CmdletBinding()]
param(
    [string]$Image = 'postgres:17-alpine',
    [int]$ReadyTimeoutSec = 90,
    [int]$HoldSeconds = 5
)

Set-StrictMode -Version 2.0
$ErrorActionPreference = 'Stop'

# Expected number of PASS/FAIL lines. A mismatch means a test was skipped or silently dropped.
$ExpectedMigrationTests = 3
$ExpectedMainTests = 56
$ExpectedConcurrencyTests = 4
$ExpectedTotal = $ExpectedMigrationTests + $ExpectedMainTests + $ExpectedConcurrencyTests

$TestsDir = $PSScriptRoot
$DraftsDir = Split-Path -Parent $TestsDir
$Migrations = @('V2_01__create_plan.sql', 'V2_02__create_simulation.sql', 'V2_03__create_simulation_result.sql')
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
    $null = Invoke-Docker -DockerArgs @('version', '--format', '{{.Server.Version}}')

    $imageCheck = Invoke-Docker -DockerArgs @('image', 'inspect', '--format', '{{.Id}}', $Image) -AllowFailure -Quiet
    if ($imageCheck.ExitCode -ne 0) {
        Write-Host "Pulling $Image ..."
        $null = Invoke-Docker -DockerArgs @('pull', $Image)
    }

    $null = Invoke-Docker -DockerArgs @('run', '-d', '--rm', '--name', $Container, '--label', $ContainerLabel,
        '--network', 'none', '--tmpfs', '/var/lib/postgresql/data',
        '-e', 'POSTGRES_HOST_AUTH_METHOD=trust',
        '-v', ($DraftsDir + ':/drafts:ro'), $Image)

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

    Write-Host '## migrations' -ForegroundColor Cyan
    foreach ($db in @('t_main', 't_conc')) {
        $null = Invoke-Psql -Database 'postgres' -PsqlArgs @('-c', "create database $db")
        foreach ($m in $Migrations) {
            $applied = Invoke-Psql -Database $db -PsqlArgs @('-f', "/drafts/$m") -AllowFailure
            if ($db -eq 't_main') { Write-Result ($applied.ExitCode -eq 0) "apply $m" }
            if ($applied.ExitCode -ne 0) { throw "migration $m failed on $db" }
        }
        $null = Invoke-Psql -Database $db -PsqlArgs @('-f', '/drafts/tests/sql/00_helpers.sql')
    }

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
    Write-Host '## 7. concurrency (two sessions)' -ForegroundColor Cyan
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
