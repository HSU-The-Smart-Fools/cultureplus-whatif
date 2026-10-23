# Backend2 Docker Compose 로컬 통합 E2E (MOCK, B1 Fixture). AWS·클라우드 자원을 쓰지 않는다.
#
# 사용(저장소 루트에서):
#   powershell -NoProfile -ExecutionPolicy Bypass -File deploy\backend2\compose-e2e.ps1 [-AppPort 18080] [-KeepVolume]
#
# 동작 (H: Healthcheck, G: 종료 신호, R: worker 재기동 복구 검사 포함):
#   1. 실행마다 고유한 compose 프로젝트(whatif-b2-e2e-<random>)로 compose.yml을 띄운다. 기존 프로젝트·볼륨은 건드리지 않는다.
#      비밀번호는 무작위로 만들어 저장소 밖 임시 env 파일에만 쓰고 끝나면 지운다. worker 켬, demo_forecast_origin=2026-10-14.
#   2. 이미지(JRE 21)·Flyway·P01~P08 HTTP 흐름·DB 저장값을 확인한다.
#   3. 앱만 재시작, DB만 재시작, compose 전체 down/up(볼륨 유지) 뒤 결과·멱등 재전송·데이터 보존을 확인한다.
#   4. 정리: compose down(볼륨 유지 옵션 없음) 후, 이 실행이 만든 볼륨 하나만 정확한 이름으로 지운다(-KeepVolume이면 남김).
#      'down -v'는 쓰지 않는다.
# 종료 코드: 0 = 모든 검사 통과, 1 = 하나라도 실패.
param(
    [int]$AppPort = 18080,
    [switch]$KeepVolume,
    # B1 Fixture 결과는 2026-10-14 기준이라 MOCK E2E는 이 값이 필요하다(비우면 서울 오늘 → 결과 검증 실패가 정상).
    [string]$DemoForecastOrigin = '2026-10-14'
)
$ErrorActionPreference = 'Continue'   # 판정은 Check로 한다(네이티브 stderr로 중단하지 않음)
$here = $PSScriptRoot
$examples = (Resolve-Path (Join-Path $here '..\..\backend\docs\contract\examples')).Path
$project = 'whatif-b2-e2e-' + [guid]::NewGuid().ToString('N').Substring(0, 8)
$volume = "${project}_whatif-b2-db"
$envFile = Join-Path ([System.IO.Path]::GetTempPath()) "$project.env"
$base = "http://127.0.0.1:$AppPort"
$failures = 0
$work = Join-Path ([System.IO.Path]::GetTempPath()) $project
New-Item -ItemType Directory -Force $work | Out-Null

function Check([string]$label, [bool]$ok, [string]$detail = '') {
    if ($ok) { Write-Host "PASS | $label" } else { Write-Host "FAIL | $label $detail"; $script:failures++ }
}
function Compose { & docker compose -p $project -f (Join-Path $here 'compose.yml') --env-file $envFile @args }
function Psql([string]$sql) { (Compose exec -T db psql -U whatif -d whatif -At -F '|' -c $sql) -join "`n" }

function Http([string]$method, [string]$path, [string]$bodyFile = $null, [string]$key = $null, [string]$rid = $null) {
    $out = Join-Path $work 'out.json'
    if (Test-Path $out) { Remove-Item $out }
    $a = @('-s', '-o', $out, '-w', '%{http_code}', '-X', $method)
    if ($bodyFile) { $a += @('-H', 'Content-Type: application/json', '--data-binary', "@$bodyFile") }
    if ($key) { $a += @('-H', "Idempotency-Key: $key") }
    if ($rid) { $a += @('-H', "X-Request-Id: $rid") }
    $code = & curl.exe @a "$base$path"
    $text = if (Test-Path $out) { [System.IO.File]::ReadAllText($out, [System.Text.Encoding]::UTF8) } else { '' }
    return [pscustomobject]@{ Code = [int]$code; Text = $text; Json = $(if ($text) { $text | ConvertFrom-Json } else { $null }) }
}

# 키 순서와 무관한 JSON 비교(배열 순서는 비교한다).
function Same($a, $b) {
    if ($null -eq $a -or $null -eq $b) { return ($null -eq $a) -and ($null -eq $b) }
    if ($a -is [System.Management.Automation.PSCustomObject]) {
        if (-not ($b -is [System.Management.Automation.PSCustomObject])) { return $false }
        $ka = @($a.PSObject.Properties.Name | Sort-Object); $kb = @($b.PSObject.Properties.Name | Sort-Object)
        if (($ka -join ',') -ne ($kb -join ',')) { return $false }
        foreach ($k in $ka) { if (-not (Same $a.$k $b.$k)) { return $false } }
        return $true
    }
    if ($a -is [array]) {
        if (-not ($b -is [array]) -or $a.Count -ne $b.Count) { return $false }
        for ($i = 0; $i -lt $a.Count; $i++) { if (-not (Same $a[$i] $b[$i])) { return $false } }
        return $true
    }
    return "$a" -ceq "$b"
}
function Example([string]$name) { Get-Content (Join-Path $examples $name) -Raw -Encoding UTF8 }
function WriteJson([string]$file, [string]$text) {
    [System.IO.File]::WriteAllText($file, $text, (New-Object System.Text.UTF8Encoding $false))
}
function WaitHealthy([string]$what) {
    for ($i = 0; $i -lt 90; $i++) {
        $r = try { Http 'GET' '/api/v1/planner/options' } catch { $null }
        if ($r -and $r.Code -eq 200) { return $true }
        Start-Sleep -Seconds 1
    }
    Check "${what}: app answers again" $false
    return $false
}
$password = [guid]::NewGuid().ToString('N')
function WriteEnv([bool]$worker) {
    [System.IO.File]::WriteAllText($envFile, @"
DB_PASSWORD=$password
APP_PORT=$AppPort
WHATIF_WORKER_ENABLED=$($worker.ToString().ToLower())
WHATIF_DEMO_FORECAST_ORIGIN=$DemoForecastOrigin
"@, (New-Object System.Text.UTF8Encoding $false))
}
# Docker가 판정한 컨테이너 health(healthy/unhealthy/starting).
function ContainerHealth { (docker inspect --format '{{.State.Health.Status}}' "$project-app-1" 2>$null) -join '' }
function WaitContainerHealth([string]$target, [int]$seconds) {
    for ($i = 0; $i -lt $seconds; $i++) {
        if ((ContainerHealth) -eq $target) { return $true }
        Start-Sleep -Seconds 1
    }
    return $false
}
# 컨테이너 안에서 관리 포트(호스트에 공개되지 않음)를 조회한다. 결과: "<본문>|<HTTP 코드>"
function Probe([string]$path) {
    ((Compose exec -T app curl -s -o - -w '|%{http_code}' "http://127.0.0.1:8081$path" 2>$null) -join '').Trim()
}

try {
    WriteEnv $true
    Write-Host "project=$project volume=$volume app=$base"
    Compose up -d --build --wait 2>&1 | Select-Object -Last 3 | ForEach-Object { "  $_" }
    Check 'compose up --wait (db healthy -> app healthy)' ($LASTEXITCODE -eq 0)

    # ---- 이미지·보안 ----
    $javaVersion = (Compose exec -T app java -version 2>&1 | Select-Object -First 1) -join ''
    Check "app container runs Java 21 ($javaVersion)" ($javaVersion -match '"21\.')
    Check 'app runs as non-root' ((Compose exec -T app id -u) -ne '0')
    $dbPorts = (docker port "$project-db-1" 2>$null) -join ''
    Check 'db publishes no host port' ([string]::IsNullOrWhiteSpace($dbPorts)) $dbPorts
    $appPorts = (docker port "$project-app-1") -join ' '
    Check "app bound to 127.0.0.1 only ($appPorts)" ($appPorts -match '^8080/tcp -> 127\.0\.0\.1:')
    Check 'image has no DB password baked in' (-not ((docker image inspect whatif-b2-app:local --format '{{json .Config.Env}}') -match $password))

    # ---- Flyway ----
    Check 'flyway: 5 successful migrations (b1 2 + b2 3)' ((Psql 'select count(*) from flyway_schema_history where success') -eq '5')
    Check 'tables plan/simulation/simulation_result/facility_master exist' ((Psql "select count(*) from information_schema.tables where table_schema='public' and table_name in ('plan','simulation','simulation_result','facility_master','facility_event_map')") -eq '5')

    # ---- P01~P03 (B1) ----
    $p01 = Http 'GET' '/api/v1/planner/options'
    Check 'P01 options = examples/01' (($p01.Code -eq 200) -and (Same $p01.Json (Example '01_options.json' | ConvertFrom-Json)))
    $p02 = Http 'GET' '/api/v1/facilities'
    Check 'P02 facilities = examples/02' (($p02.Code -eq 200) -and (Same $p02.Json (Example '02_facilities.json' | ConvertFrom-Json)))
    $p03 = Http 'GET' '/api/v1/facilities/FAC_DEMO_001'
    Check 'P03 facility detail = examples/03' (($p03.Code -eq 200) -and (Same $p03.Json (Example '03_facility_detail.json' | ConvertFrom-Json)))

    # ---- P04 -> P05 -> P06 -> worker -> P07 -> P08 ----
    $p04Body = Join-Path $work 'p04.json'; WriteJson $p04Body (Example '04_structure_request.json')
    $p04 = Http 'POST' '/api/v1/plans/structure' $p04Body
    Check 'P04 -> 200, DRAFT plan (B1 fixture I01: no candidates)' (($p04.Code -eq 200) -and ($p04.Json.plan_version -eq 1) -and ($p04.Json.attributes.Count -eq 0))
    $plan = $p04.Json.plan_id
    Check 'P04 plan stored as DRAFT' ((Psql "select state from plan where plan_id='$plan'") -eq 'DRAFT')

    $scenario = (Example '06_simulation_request.json').TrimEnd().TrimEnd('}') + ", `"plan_id`": `"$plan`", `"plan_version`": 1}"
    $scenarioBody = Join-Path $work 'scenario.json'; WriteJson $scenarioBody $scenario
    $p05 = Http 'POST' '/api/v1/simulations/validate' $scenarioBody
    Check 'P05 -> 200 valid=true' (($p05.Code -eq 200) -and $p05.Json.valid)
    $p06 = Http 'POST' '/api/v1/simulations' $scenarioBody 'KEY_COMPOSE_E2E_0001' 'REQ_COMPOSE_E2E'
    Check 'P06 -> 202 QUEUED' (($p06.Code -eq 202) -and ($p06.Json.status -eq 'QUEUED') -and ($p06.Json.plan_id -eq $plan))
    $sim = $p06.Json.simulation_id

    $final = $null
    for ($i = 0; $i -lt 60; $i++) {
        $p07 = Http 'GET' "/api/v1/simulations/$sim/status"
        if ($p07.Json.status -in @('COMPLETED', 'FALLBACK', 'FAILED', 'UNSUPPORTED')) { $final = $p07; break }
        Start-Sleep -Milliseconds 500
    }
    Check 'P07 reaches COMPLETED 100 (worker I03->I04->I05)' (($null -ne $final) -and ($final.Json.status -eq 'COMPLETED') -and ($final.Json.progress -eq 100) -and ($final.Json.poll_after_ms -eq 0))
    $p08 = Http 'GET' "/api/v1/simulations/$sim/result"
    $expected = (Example '11_simulation_result_response.json').Replace('SIM_DEMO_001', $sim).Replace('PLN_DEMO_001', $plan) | ConvertFrom-Json
    Check 'P08 -> 200 = examples/11 (ids replaced)' (($p08.Code -eq 200) -and (Same $p08.Json $expected))
    $replay = Http 'POST' '/api/v1/simulations' $scenarioBody 'KEY_COMPOSE_E2E_0001'
    Check 'P06 same key -> first 202 again' (($replay.Code -eq 202) -and (Same $replay.Json $p06.Json))

    Check 'DB: COMPLETED|100|DONE|attempts 0|request id' ((Psql "select status, progress, dispatch_state, attempts, request_id from simulation where simulation_id='$sim'") -eq 'COMPLETED|100|DONE|0|REQ_COMPOSE_E2E')
    Check 'DB: one simulation, one result, plan SEALED' ((Psql "select (select count(*) from simulation)||'|'||(select count(*) from simulation_result)||'|'||(select state from plan where plan_id='$plan')") -eq '1|1|SEALED')
    Check 'single app container (no duplicate worker)' (@(Compose ps -q app).Count -eq 1)
    $p08Bytes = $p08.Text

    # ---- 재기동 ----
    Compose restart app 2>&1 | Out-Null
    if (WaitHealthy 'restart app') {
        $r = Http 'GET' "/api/v1/simulations/$sim/result"
        Check 'restart app: P08 unchanged (bytes)' (($r.Code -eq 200) -and ($r.Text -eq $p08Bytes))
        Check 'restart app: no duplicate migration' ((Psql 'select count(*) from flyway_schema_history') -eq '5')
        $logs = (Compose logs app 2>&1) -join "`n"
        Check 'restart app: Flyway "No migration necessary"' ($logs -match 'No migration necessary')
    }

    Compose restart db 2>&1 | Out-Null
    $ok = $false
    for ($i = 0; $i -lt 60 -and -not $ok; $i++) {
        $r = try { Http 'GET' "/api/v1/simulations/$sim/result" } catch { $null }
        if ($r -and $r.Code -eq 200) { $ok = $true } else { Start-Sleep -Seconds 1 }
    }
    Check 'restart db: app reconnects, P08 unchanged' ($ok -and ($r.Text -eq $p08Bytes))
    $s = Http 'GET' "/api/v1/simulations/$sim/status"
    Check 'restart db: P07 still COMPLETED' ($s.Json.status -eq 'COMPLETED')

    Compose down 2>&1 | Out-Null
    Check 'compose down keeps the volume' ((docker volume ls -q --filter "name=^$volume$") -eq $volume)
    Compose up -d --wait 2>&1 | Out-Null
    if (WaitHealthy 'compose down/up') {
        $r = Http 'GET' "/api/v1/simulations/$sim/result"
        Check 'down/up: P08 unchanged (bytes)' (($r.Code -eq 200) -and ($r.Text -eq $p08Bytes))
        $again = Http 'POST' '/api/v1/simulations' $scenarioBody 'KEY_COMPOSE_E2E_0001'
        Check 'down/up: same key -> first 202' (($again.Code -eq 202) -and (Same $again.Json $p06.Json))
        Check 'down/up: data preserved, migrations not repeated' ((Psql "select (select count(*) from simulation)||'|'||(select count(*) from flyway_schema_history)") -eq '1|5')
        $other = Http 'POST' '/api/v1/simulations' $scenarioBody 'KEY_COMPOSE_E2E_0002'
        Check 'down/up: plan reuse with new key -> 409 PLAN_ALREADY_USED' (($other.Code -eq 409) -and ($other.Json.error.code -eq 'PLAN_ALREADY_USED'))
    }
    $warn = ((Compose logs app 2>&1) | Select-String -Pattern ' ERROR ' | Measure-Object).Count
    Check 'app log has no ERROR lines' ($warn -eq 0) "($warn)"

    # ======== H. Healthcheck (Actuator readiness·liveness, 관리 포트 8081은 컨테이너 안에서만) ========
    Check 'H: container health = healthy (readiness)' (WaitContainerHealth 'healthy' 60) (ContainerHealth)
    Check 'H: readiness {"status":"UP"} 200' ((Probe '/actuator/health/readiness') -eq '{"status":"UP"}|200')
    Check 'H: liveness {"status":"UP"} 200' ((Probe '/actuator/health/liveness') -eq '{"status":"UP"}|200')
    Check 'H: management port not published (only 8080 mapped)' (@(docker port "$project-app-1").Count -eq 1)
    Check 'H: management port unreachable from host' ((& curl.exe -s -o NUL -w '%{http_code}' --max-time 2 "http://127.0.0.1:8081/actuator/health") -eq '000')
    Check 'H: no actuator on public API port (404)' ((Http 'GET' '/actuator/health').Code -eq 404)
    $restartsBefore = (docker inspect --format '{{.RestartCount}}' "$project-app-1") -join ''

    Compose stop db 2>&1 | Out-Null
    $down = $false
    for ($i = 0; $i -lt 40 -and -not $down; $i++) {
        if ((Probe '/actuator/health/readiness') -eq '{"status":"DOWN"}|503') { $down = $true } else { Start-Sleep -Seconds 1 }
    }
    Check 'H: DB stopped -> readiness DOWN 503 (no details)' $down
    Check 'H: DB stopped -> liveness still UP (no restart reason)' ((Probe '/actuator/health/liveness') -eq '{"status":"UP"}|200')
    Check 'H: DB stopped -> container unhealthy' (WaitContainerHealth 'unhealthy' 40) (ContainerHealth)
    Check 'H: DB stopped -> app process kept running (not restarted)' (((docker inspect --format '{{.State.Running}} {{.RestartCount}}' "$project-app-1") -join '') -eq "true $restartsBefore")
    Compose start db 2>&1 | Out-Null
    Check 'H: DB back -> container healthy again' (WaitContainerHealth 'healthy' 90) (ContainerHealth)
    Check 'H: DB back -> readiness UP, P08 unchanged' (((Probe '/actuator/health/readiness') -eq '{"status":"UP"}|200') -and ((Http 'GET' "/api/v1/simulations/$sim/result").Text -eq $p08Bytes))

    # ======== G. 종료 신호 처리 ========
    $t0 = Get-Date
    Compose stop app 2>&1 | Out-Null
    $stopSeconds = [int]((Get-Date) - $t0).TotalSeconds
    $exit = (docker inspect --format '{{.State.ExitCode}}' "$project-app-1") -join ''
    $stopLogs = (Compose logs app 2>&1) -join "`n"
    Check "G: SIGTERM -> JVM exits by itself in ${stopSeconds}s (exit $exit, not 137 SIGKILL)" (($exit -ne '137') -and ($stopSeconds -lt 60))
    Check 'G: graceful web shutdown logged' ($stopLogs -match 'Graceful shutdown complete|Commencing graceful shutdown')
    Check 'G: DB pool closed on shutdown' ($stopLogs -match 'HikariPool-1 - Shutdown completed')
    Compose start app 2>&1 | Out-Null
    Check 'G: app starts again healthy' (WaitContainerHealth 'healthy' 90) (ContainerHealth)

    # ======== R. worker 재기동 복구 (실제 컨테이너. 재현이 어려운 중간 상태는 SQL로 만든다: 테스트 전용) ========
    WriteEnv $false
    Compose up -d --wait app 2>&1 | Out-Null
    Check 'R: app recreated with worker OFF' (((Compose exec -T app printenv WHATIF_WORKER_ENABLED) -join '') -eq 'false')
    $direct = Join-Path $work 'direct.json'; WriteJson $direct (Example '06_simulation_request.json')
    $ids = @{}
    foreach ($c in 'A', 'B', 'C', 'D', 'E') {
        $r = Http 'POST' '/api/v1/simulations' $direct "KEY_RECOVERY_${c}_0001"
        $ids[$c] = $r.Json.simulation_id
    }
    Check 'R: 5 jobs accepted while worker is off (QUEUED, no ai_job_id)' ((Psql "select count(*) from simulation where status='QUEUED' and ai_job_id is null and simulation_id in ('$($ids.A)','$($ids.B)','$($ids.C)','$($ids.D)','$($ids.E)')") -eq '5')
    Start-Sleep -Seconds 5
    $untouched = Psql "select string_agg(version||':'||attempts||':'||status, ',' order by simulation_id) from simulation where simulation_id in ('$($ids.A)','$($ids.B)','$($ids.C)','$($ids.D)','$($ids.E)')"
    Check 'R: worker OFF really idle (5s later all version 0, attempts 0, QUEUED)' ($untouched -eq '0:0:QUEUED,0:0:QUEUED,0:0:QUEUED,0:0:QUEUED,0:0:QUEUED') $untouched
    # B: I03 접수 후 앱이 죽음 → ai_job_id 저장·POLLING, 죽은 worker의 lease가 25초 남음
    $u = $null
    $u = Psql "update simulation set ai_job_id='JOB_$($ids.B)', dispatch_state='POLLING', version=2, lease_until=now()+interval '25 seconds' where simulation_id='$($ids.B)'"
    Check 'R-B: test state injected (UPDATE 1)' ($u -eq 'UPDATE 1') $u
    # C: AI 완료 후 결과 저장 전에 죽음 → RUNNING·SAVE_RESULT·99, lease 만료
    $u = $null
    $u = Psql "update simulation set ai_job_id='JOB_$($ids.C)', dispatch_state='POLLING', status='RUNNING', progress=99, current_step='SAVE_RESULT', version=4, lease_until=now()-interval '1 second' where simulation_id='$($ids.C)'"
    Check 'R-C: test state injected (UPDATE 1)' ($u -eq 'UPDATE 1') $u
    # D: deadline이 이미 지남(I03 전)
    $u = $null
    $u = Psql "update simulation set created_at=now()-interval '200 seconds', updated_at=now()-interval '200 seconds', next_attempt_at=now()-interval '200 seconds', deadline_at=now()-interval '20 seconds' where simulation_id='$($ids.D)'"
    Check 'R-D: test state injected (UPDATE 1)' ($u -eq 'UPDATE 1') $u
    # E: I03 응답 유실(이전 worker가 claim해 보냈을 수 있음, ai_job_id 없음), deadline 40초 뒤
    $u = $null
    $u = Psql "update simulation set version=2, created_at=now()-interval '140 seconds', updated_at=now()-interval '140 seconds', next_attempt_at=now()-interval '140 seconds', deadline_at=now()+interval '40 seconds' where simulation_id='$($ids.E)'"
    Check 'R-E: test state injected (UPDATE 1)' ($u -eq 'UPDATE 1') $u

    WriteEnv $true
    Compose up -d --wait app 2>&1 | Out-Null
    Check 'R: app recreated with worker ON' (((Compose exec -T app printenv WHATIF_WORKER_ENABLED) -join '') -eq 'true')
    Start-Sleep -Seconds 4
    Check 'R-B: lease of the dead worker still valid -> not taken yet' ((Psql "select status||'|'||dispatch_state from simulation where simulation_id='$($ids.B)'") -eq 'QUEUED|POLLING')
    $eDeferred = Psql "select status||'|'||(ai_job_id is null)||'|'||(attempts>0) from simulation where simulation_id='$($ids.E)'"
    Check 'R-E: I03 not resent while idempotency unverified (deferred, ai_job_id null, attempts>0)' ($eDeferred -eq 'QUEUED|true|true') $eDeferred

    $terminal = "('COMPLETED','FALLBACK','FAILED','UNSUPPORTED')"
    for ($i = 0; $i -lt 90; $i++) {
        $n = Psql "select count(*) from simulation where status in $terminal and simulation_id in ('$($ids.A)','$($ids.B)','$($ids.C)','$($ids.D)','$($ids.E)')"
        if ($n -eq '5') { break }
        Start-Sleep -Seconds 1
    }
    function Row([string]$id) { Psql "select status||'|'||progress||'|'||coalesce(ai_job_id,'-')||'|'||coalesce(failed_step,'-')||'|'||coalesce(error_jsonb->>'code','-')||'|'||(select count(*) from simulation_result r where r.simulation_id=s.simulation_id) from simulation s where simulation_id='$id'" }
    Check 'R-A: QUEUED job (no ai_job_id) resumed after restart -> COMPLETED, 1 result' ((Row $ids.A) -eq "COMPLETED|100|JOB_$($ids.A)|-|-|1") (Row $ids.A)
    Check 'R-B: after lease expiry resumed with the SAME ai_job_id (I04) -> COMPLETED, 1 result' ((Row $ids.B) -eq "COMPLETED|100|JOB_$($ids.B)|-|-|1") (Row $ids.B)
    Check 'R-C: AI done/result not saved -> I05 again, saved once -> COMPLETED, 1 result' ((Row $ids.C) -eq "COMPLETED|100|JOB_$($ids.C)|-|-|1") (Row $ids.C)
    Check 'R-D: deadline passed -> FAILED AI_TIMEOUT at DISPATCH, no AI job, no result' ((Row $ids.D) -eq 'FAILED|0|-|DISPATCH|AI_TIMEOUT|0') (Row $ids.D)
    Check 'R-E: I03-lost job is NOT recovered (policy): FAILED AI_TIMEOUT at deadline, no result' ((Row $ids.E) -eq 'FAILED|0|-|DISPATCH|AI_TIMEOUT|0') (Row $ids.E)
    $p08d = Http 'GET' "/api/v1/simulations/$($ids.D)/result"
    Check 'R-D: P08 -> 500 SIMULATION_FAILED, P07 keeps AI_TIMEOUT cause' (($p08d.Code -eq 500) -and ((Http 'GET' "/api/v1/simulations/$($ids.D)/status").Json.error.code -eq 'AI_TIMEOUT'))
    Check 'R: earlier COMPLETED result untouched' ((Http 'GET' "/api/v1/simulations/$sim/result").Text -eq $p08Bytes)
    Check 'R: replay of a recovered job key -> its first 202' ((Http 'POST' '/api/v1/simulations' $direct 'KEY_RECOVERY_A_0001').Json.simulation_id -eq $ids.A)
}
finally {
    if (Test-Path $envFile) {
        Compose down 2>&1 | Out-Null
        if (-not $KeepVolume) {
            # 이 실행이 만든 볼륨 하나만 정확한 이름으로 지운다(다른 볼륨은 건드리지 않는다).
            if ((docker volume ls -q --filter "name=^$volume$") -eq $volume) { docker volume rm $volume | Out-Null }
        }
        Remove-Item $envFile -Force
    }
    Remove-Item $work -Recurse -Force -ErrorAction SilentlyContinue
    Write-Host ("cleanup: containers=" + ((docker ps -a -q --filter "label=com.docker.compose.project=$project") -join ',') +
            " volume=" + $(if ($KeepVolume) { "$volume (kept)" } else { ((docker volume ls -q --filter "name=^$volume$") -join ',') }))
}
Write-Host ($(if ($failures -eq 0) { 'RESULT: SUCCESS' } else { "RESULT: FAILURE ($failures failed)" }))
exit $(if ($failures -eq 0) { 0 } else { 1 })
