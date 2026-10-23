# Backend2 다중 인스턴스 검증: 같은 PostgreSQL을 쓰는 Spring Boot 앱 2개(App A = app, App B = app-b), 둘 다 worker ON.
# 로컬 Docker만 쓴다(AWS 없음). AI는 B1 Fixture(MOCK)라 "외부 AI 서버에서 I03가 정확히 한 번"은 이 시험으로 보장하지 않는다.
#
# 사용(저장소 루트에서):
#   powershell -NoProfile -ExecutionPolicy Bypass -File deploy\backend2\compose-multi-e2e.ps1 [-AppPort 18082] [-KeepVolume]
#
# 단계:
#   P. P06 동시 멱등: 같은 key·body를 A와 B에 같은 순간 전송, 다른 body 동시 전송, Plan 재사용
#   M. 다중 작업: 두 앱 worker가 나눠 처리, 결과 1건, 완료 전환 1번(앱 DEBUG 로그로 어느 앱이 처리했는지 확인)
#   K. 실제 SIGKILL: 테스트용 DB 잠금(simulation_result EXCLUSIVE)으로 두 앱 worker를 결과 저장 트랜잭션 안에 멈춘 뒤
#      App B를 docker kill(SIGKILL). B의 작업은 lease 만료 후 A가 재선점해 완료, 늦은 version 갱신 차단
#   D. App B 재시작 후 두 앱이 다시 처리, 기존 결과 불변
#   H. 두 앱 readiness, DB 정지 → 둘 다 DOWN·unhealthy, DB 복구 → healthy, 오류 응답에 내부 정보 없음
#   S. SQL 주입(테스트 전용): deadline 초과, I03 응답 유실 → 두 worker 모두 I03를 다시 보내지 않고 FAILED AI_TIMEOUT
#   L. 로그: 비밀번호 미노출
# 정리: compose down(볼륨 유지 옵션 없음) 후 이 실행의 볼륨 하나만 이름으로 지운다. 'down -v'는 쓰지 않는다.
param(
    [int]$AppPort = 18082,
    [switch]$KeepVolume,
    [string]$DemoForecastOrigin = '2026-10-14'
)
$ErrorActionPreference = 'Continue'   # 판정은 Check로 한다
[Console]::OutputEncoding = New-Object System.Text.UTF8Encoding $false
$here = $PSScriptRoot
$examples = (Resolve-Path (Join-Path $here '..\..\backend\docs\contract\examples')).Path
$project = 'whatif-b2-multi-' + [guid]::NewGuid().ToString('N').Substring(0, 8)
$volume = "${project}_whatif-b2-db"
$envFile = Join-Path ([System.IO.Path]::GetTempPath()) "$project.env"
$work = Join-Path ([System.IO.Path]::GetTempPath()) $project
New-Item -ItemType Directory -Force $work | Out-Null
$A = "$project-app-1"
$B = "$project-app-b-1"
$DB = "$project-db-1"
$failures = 0
$passes = 0
$password = [guid]::NewGuid().ToString('N')

function Check([string]$label, [bool]$ok, [string]$detail = '') {
    if ($ok) { Write-Host "PASS | $label"; $script:passes++ } else { Write-Host "FAIL | $label $detail"; $script:failures++ }
}
function Note([string]$text) { Write-Host "NOTE | $text" }
function WriteEnv([bool]$worker) {
    [System.IO.File]::WriteAllText($envFile, @"
DB_PASSWORD=$password
APP_PORT=$AppPort
WHATIF_WORKER_ENABLED=$($worker.ToString().ToLower())
WHATIF_DEMO_FORECAST_ORIGIN=$DemoForecastOrigin
"@, (New-Object System.Text.UTF8Encoding $false))
}
function Compose { & docker compose -p $project -f (Join-Path $here 'compose.yml') -f (Join-Path $here 'compose.multi-test.yml') --env-file $envFile @args }
function Psql([string]$sql) { (docker exec $DB psql -U whatif -d whatif -At -F '|' -c $sql 2>&1) -join "`n" }
function Example([string]$name) { Get-Content (Join-Path $examples $name) -Raw -Encoding UTF8 }
function WriteJson([string]$file, [string]$text) { [System.IO.File]::WriteAllText($file, $text, (New-Object System.Text.UTF8Encoding $false)) }
function Health([string]$container) { (docker inspect --format '{{.State.Health.Status}}' $container 2>$null) -join '' }
function WaitHealth([string]$container, [string]$target, [int]$seconds) {
    for ($i = 0; $i -lt $seconds; $i++) { if ((Health $container) -eq $target) { return $true }; Start-Sleep -Seconds 1 }
    return $false
}
function Probe([string]$container, [string]$path) {
    ((docker exec $container curl -s -o - -w '|%{http_code}' "http://127.0.0.1:8081$path" 2>$null) -join '').Trim()
}
# 본문 파일을 두 앱 컨테이너의 /tmp에 넣는다(App B는 호스트 포트가 없어 컨테이너 안에서 요청한다).
function PutBody([string]$name, [string]$text) {
    $f = Join-Path $work $name; WriteJson $f $text
    foreach ($c in $A, $B) { docker cp $f "${c}:/tmp/$name" 2>&1 | Out-Null }
}
function Parse($lines) {
    $all = @($lines | ForEach-Object { "$_" })
    $code = if ($all.Count -gt 0) { $all[-1].Trim() } else { '000' }
    $text = if ($all.Count -gt 1) { ($all[0..($all.Count - 2)] -join "`n") } else { '' }
    $json = $null; if ($text) { try { $json = $text | ConvertFrom-Json } catch { } }
    [pscustomobject]@{ Code = $code; Text = $text; Json = $json }
}
# 컨테이너 안에서 그 앱의 8080으로 요청한다.
function InApp([string]$container, [string]$method, [string]$path, [string]$body = '', [string]$key = '', [string]$rid = '') {
    $a = @('exec', $container, 'curl', '-s', '-w', '\n%{http_code}', '-X', $method)
    if ($body) { $a += @('-H', 'Content-Type: application/json', '--data-binary', "@/tmp/$body") }
    if ($key) { $a += @('-H', "Idempotency-Key: $key") }
    if ($rid) { $a += @('-H', "X-Request-Id: $rid") }
    Parse (& docker @a "http://127.0.0.1:8080$path" 2>$null)
}
# A와 B에 같은 순간(컨테이너 시계 기준 barrier) P06을 보낸다.
function Pair([string]$bodyA, [string]$keyA, [string]$bodyB, [string]$keyB) {
    $t = [int64]((docker exec $A date +%s%N) -join '') + 6000000000
    $block = {
        param($container, $body, $key, $t)
        $cmd = "while [ `$(date +%s%N) -lt $t ]; do :; done; curl -s -w '\n%{http_code}' -X POST -H 'Content-Type: application/json' -H 'Idempotency-Key: $key' --data-binary @/tmp/$body http://127.0.0.1:8080/api/v1/simulations"
        docker exec $container sh -c $cmd
    }
    $ja = Start-Job -ScriptBlock $block -ArgumentList $A, $bodyA, $keyA, $t
    $jb = Start-Job -ScriptBlock $block -ArgumentList $B, $bodyB, $keyB, $t
    $ra = Parse (Receive-Job $ja -Wait -AutoRemoveJob)
    $rb = Parse (Receive-Job $jb -Wait -AutoRemoveJob)
    return @($ra, $rb)
}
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
# 앱 로그의 "worker tick processed [JobResult[simulationId=..., outcome=...], ...]"를 (앱, 작업, 결과)로 모은다.
function Events([string]$tag, [string]$container) {
    docker logs $container 2>&1 | ForEach-Object { "$_" } | Where-Object { $_ -match 'worker tick processed' } | ForEach-Object {
        foreach ($m in [regex]::Matches($_, 'simulationId=(SIM_[0-9A-Za-z]+), outcome=([A-Z_]+)')) {
            [pscustomobject]@{ App = $tag; Sim = $m.Groups[1].Value; Outcome = $m.Groups[2].Value }
        }
    }
}
function SqlList($ids) { "'" + (@($ids) -join "','") + "'" }
function WaitTerminal($ids, [int]$seconds) {
    $n = @($ids).Count
    for ($i = 0; $i -lt $seconds; $i++) {
        if ((Psql "select count(*) from simulation where status in ('COMPLETED','FALLBACK','FAILED','UNSUPPORTED') and simulation_id in ($(SqlList $ids))") -eq "$n") { return $true }
        Start-Sleep -Seconds 1
    }
    return $false
}
function Submit([string]$container, [string]$prefix, [int]$count) {
    $ids = @()
    for ($i = 1; $i -le $count; $i++) {
        $r = InApp $container 'POST' '/api/v1/simulations' 'direct.json' ("KEY_{0}_{1:D4}" -f $prefix, $i)
        if ($r.Code -eq '202') { $ids += $r.Json.simulation_id }
    }
    return $ids
}
# 각 작업의 결과 행 수와 상태 요약
function OneResultEach($ids) {
    Psql "select count(*) from simulation s where s.simulation_id in ($(SqlList $ids)) and s.status='COMPLETED' and (select count(*) from simulation_result r where r.simulation_id=s.simulation_id)=1"
}

$events = @()
try {
    WriteEnv $true
    Write-Host "project=$project volume=$volume appA=127.0.0.1:$AppPort appB=(no host port)"
    Compose up -d --build --wait 2>&1 | Select-Object -Last 4 | ForEach-Object { "  $_" }
    Check 'up: db, App A, App B all healthy' ((Health $A) -eq 'healthy' -and (Health $B) -eq 'healthy' -and ((docker inspect --format '{{.State.Health.Status}}' $DB) -join '') -eq 'healthy')
    Check 'App A: only 127.0.0.1 API port published' (((docker port $A) -join ' ') -match '^8080/tcp -> 127\.0\.0\.1:\d+$')
    Check 'App B: no host port published' ([string]::IsNullOrWhiteSpace(((docker port $B 2>$null) -join '')))
    Check 'db: no host port published' ([string]::IsNullOrWhiteSpace(((docker port $DB 2>$null) -join '')))
    Check 'both workers ON' ((((docker exec $A printenv WHATIF_WORKER_ENABLED) -join '') -eq 'true') -and (((docker exec $B printenv WHATIF_WORKER_ENABLED) -join '') -eq 'true'))
    Check 'flyway: 5 migrations once (two apps started on one DB)' ((Psql 'select count(*)||''|''||count(distinct version) from flyway_schema_history') -eq '5|5')
    foreach ($c in @(@('A', $A), @('B', $B))) {
        Check "H: App $($c[0]) readiness UP / liveness UP" (((Probe $c[1] '/actuator/health/readiness') -eq '{"status":"UP"}|200') -and ((Probe $c[1] '/actuator/health/liveness') -eq '{"status":"UP"}|200'))
    }

    PutBody 'direct.json' (Example '06_simulation_request.json')
    PutBody 'p04.json' (Example '04_structure_request.json')

    # ================= P. P06 동시 멱등 =================
    $rounds = 5
    $okRounds = 0
    for ($k = 1; $k -le $rounds; $k++) {
        $plan = (InApp $A 'POST' '/api/v1/plans/structure' 'p04.json').Json.plan_id
        PutBody "plan$k.json" ((Example '06_simulation_request.json').TrimEnd().TrimEnd('}') + ", `"plan_id`": `"$plan`", `"plan_version`": 1}")
        $key = "KEY_CONCURRENT_$k"
        $r = Pair "plan$k.json" $key "plan$k.json" $key
        $rowCount = Psql "select (select count(*) from simulation where idempotency_key='$key')||'|'||(select count(*) from simulation where plan_id='$plan')||'|'||(select count(*)||':'||max(state) from plan where plan_id='$plan')"
        $same = ($r[0].Code -eq '202') -and ($r[1].Code -eq '202') -and (Same $r[0].Json $r[1].Json)
        if ($same -and $rowCount -eq '1|1|1:SEALED') { $okRounds++ } else { Note "round $k A=$($r[0].Code) B=$($r[1].Code) rows=$rowCount" }
        if ($k -eq 1) { $firstKey = $key; $firstPlanBody = "plan1.json"; $firstAccepted = $r[0].Json }
    }
    Check "P: same key + same body sent to A and B at the same instant ($rounds rounds) -> identical 202, 1 simulation, 1 SEALED plan" ($okRounds -eq $rounds) "($okRounds/$rounds)"
    $varied = (Example '06_simulation_request.json').Replace('"adult_fee_krw": 5000', '"adult_fee_krw": 6000')   # Plan 원문 3필드(program_name·event_type·description)는 그대로
    $plan = (InApp $A 'POST' '/api/v1/plans/structure' 'p04.json').Json.plan_id
    PutBody 'conf1.json' ((Example '06_simulation_request.json').TrimEnd().TrimEnd('}') + ", `"plan_id`": `"$plan`", `"plan_version`": 1}")
    PutBody 'conf2.json' ($varied.TrimEnd().TrimEnd('}') + ", `"plan_id`": `"$plan`", `"plan_version`": 1}")
    $r = Pair 'conf1.json' 'KEY_CONFLICT_0001' 'conf2.json' 'KEY_CONFLICT_0001'
    $codes = @($r[0].Code, $r[1].Code) | Sort-Object
    $loser = @($r | Where-Object { $_.Code -eq '409' })
    Check 'P: same key + different body at the same instant -> one 202, one 409 IDEMPOTENCY_CONFLICT' ((($codes -join ',') -eq '202,409') -and ($loser.Count -eq 1) -and ($loser[0].Json.error.code -eq 'IDEMPOTENCY_CONFLICT')) "($($codes -join ',')) 409 body: $(@($loser)[0].Text)"
    Check 'P: conflict left exactly 1 simulation for the key and plan' ((Psql "select count(*) from simulation where idempotency_key='KEY_CONFLICT_0001' or plan_id='$plan'") -eq '1')
    $x = InApp $B 'POST' '/api/v1/simulations' $firstPlanBody $firstKey
    Check 'P: later replay via the other app -> first 202' (($x.Code -eq '202') -and (Same $x.Json $firstAccepted))
    $x = InApp $B 'POST' '/api/v1/simulations' 'direct.json' $firstKey
    Check 'P: same key, different body via B -> 409 IDEMPOTENCY_CONFLICT' (($x.Code -eq '409') -and ($x.Json.error.code -eq 'IDEMPOTENCY_CONFLICT'))
    $x = InApp $B 'POST' '/api/v1/simulations' $firstPlanBody 'KEY_PLAN_REUSE_0001'
    Check 'P: used plan with a new key via B -> 409 PLAN_ALREADY_USED' (($x.Code -eq '409') -and ($x.Json.error.code -eq 'PLAN_ALREADY_USED'))
    $bad = @($r + $x) | Where-Object { $_.Text -match 'Exception|org\.postgresql|SQLState|jdbc:|\bat com\.' }
    Check 'P: 409 bodies carry no internal exception text' ($bad.Count -eq 0)
    $pIds = @((Psql "select simulation_id from simulation where idempotency_key like 'KEY_CONCURRENT_%' or idempotency_key='KEY_CONFLICT_0001'") -split "`n" | Where-Object { $_ })

    # ================= M. 다중 작업 =================
    $mIds = @()
    for ($i = 1; $i -le 10; $i++) {
        foreach ($c in @(@('A', $A), @('B', $B))) {
            $r = InApp $c[1] 'POST' '/api/v1/simulations' 'direct.json' ("KEY_MULTI_{0}_{1:D4}" -f $c[0], $i)
            if ($r.Code -eq '202') { $mIds += $r.Json.simulation_id }
        }
    }
    Check 'M: 20 jobs accepted (10 via A, 10 via B)' ($mIds.Count -eq 20)
    Check 'M: all 20 + P-phase jobs reach a terminal state' (WaitTerminal ($mIds + $pIds) 90)
    Check 'M: every job COMPLETED with exactly 1 result row' ((OneResultEach ($mIds + $pIds)) -eq "$(($mIds + $pIds).Count)")
    $ev = @(Events 'A' $A) + @(Events 'B' $B)
    $mEv = @($ev | Where-Object { $mIds -contains $_.Sim })
    $byApp = $mEv | Where-Object Outcome -eq 'COMPLETED' | Group-Object App | ForEach-Object { "$($_.Name)=$($_.Count)" }
    Note ("M: COMPLETED transitions by app: " + ($byApp -join ', '))
    Check 'M: both apps completed some of the jobs (work was shared)' (@($byApp).Count -eq 2)
    $dupDone = @($ev | Where-Object Outcome -eq 'COMPLETED' | Group-Object Sim | Where-Object Count -gt 1)
    $dupDispatch = @($ev | Where-Object Outcome -eq 'DISPATCHED' | Group-Object Sim | Where-Object Count -gt 1)
    Check 'M/B: no job completed twice across the two apps' ($dupDone.Count -eq 0) "($($dupDone.Count))"
    Check 'M/B: I03 sent once per job across the two apps (DISPATCHED once)' ($dupDispatch.Count -eq 0) "($($dupDispatch.Count))"
    $lost = @($ev | Where-Object { $_.Outcome -in 'OWNERSHIP_LOST', 'RESULT_SAVE_RETRY' })
    Note "M: OWNERSHIP_LOST/RESULT_SAVE_RETRY outcomes = $($lost.Count)"
    $doneQuery = "select md5(string_agg(simulation_id||public_result_jsonb::text, ',' order by simulation_id)) from simulation_result where simulation_id in ($(SqlList ($mIds + $pIds)))"
    $doneBefore = Psql $doneQuery

    # ================= K. 실제 SIGKILL (결과 저장 트랜잭션 안) =================
    $lockJob = Start-Job -ScriptBlock { param($db) docker exec $db psql -U whatif -d whatif -c "begin; lock table simulation_result in exclusive mode; select pg_sleep(180); commit;" 2>&1 } -ArgumentList $DB
    $locked = $false
    for ($i = 0; $i -lt 30 -and -not $locked; $i++) {
        $locked = (Psql "select count(*) from pg_locks l join pg_class c on c.oid=l.relation where c.relname='simulation_result' and l.mode='ExclusiveLock' and l.granted") -eq '1'
        if (-not $locked) { Start-Sleep -Milliseconds 500 }
    }
    Check 'K: test lock on simulation_result held (test-only hook, no app code)' $locked
    $kIds = Submit $A 'KILL' 8
    $ipA = (docker inspect --format '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' $A) -join ''
    $ipB = (docker inspect --format '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' $B) -join ''
    # 각 worker는 tick 하나가 끝나야 다음 claim을 하므로, 결과 저장에서 막히면 더 가져가지 않는다.
    # 두 앱이 각각 1건 이상 저장 대기에 걸리고 상태가 3초간 변하지 않을 때까지 기다린다(분배는 tick 시점에 따라 다르다).
    $blocked = ''; $prev = ''; $stable = 0; $kA = 0; $kB = 0
    for ($i = 0; $i -lt 60 -and $stable -lt 3; $i++) {
        $blocked = Psql "select coalesce(sum(case when host(client_addr)='$ipA' then 1 else 0 end),0)||'|'||coalesce(sum(case when host(client_addr)='$ipB' then 1 else 0 end),0) from pg_stat_activity where wait_event_type='Lock' and query ilike 'insert into simulation_result%'"
        $parts = $blocked -split '\|'; $kA = [int]$parts[0]; $kB = [int]$parts[1]
        if ($kA -ge 1 -and $kB -ge 1 -and $blocked -eq $prev) { $stable++ } else { $stable = 0 }
        $prev = $blocked
        Start-Sleep -Seconds 1
    }
    $saving = Psql "select count(*) from simulation where simulation_id in ($(SqlList $kIds)) and status='RUNNING' and current_step='SAVE_RESULT' and progress=99 and lease_until > now()"
    Check "K: both apps stuck inside result saving with valid leases (A=$kA, B=$kB blocked)" (($kA -ge 1) -and ($kB -ge 1) -and ([int]$saving -ge ($kA + $kB))) "(saving=$saving)"
    $snapshot = Psql "select string_agg(simulation_id||':'||version, ',' order by simulation_id) from simulation where simulation_id in ($(SqlList $kIds))"
    docker kill --signal KILL $B 2>&1 | Out-Null
    Start-Sleep -Seconds 3
    $state = (docker inspect --format '{{.State.Running}}|{{.State.ExitCode}}|{{.RestartCount}}' $B) -join ''
    Check 'K: App B killed with SIGKILL (exit 137), not restarted' ($state -eq 'false|137|0') $state
    Check 'K: App A still serving and ready' (((Probe $A '/actuator/health/readiness') -eq '{"status":"UP"}|200') -and ((InApp $A 'GET' '/api/v1/planner/options').Code -eq '200'))
    Psql "select pg_terminate_backend(pid) from pg_stat_activity where query like '%pg_sleep(180)%' and pid <> pg_backend_pid()" | Out-Null
    Remove-Job $lockJob -Force -ErrorAction SilentlyContinue
    # A는 자기 저장 대기 작업을 바로 끝내고, 아무도 안 가져간 작업도 몇 tick 안에 끝낸다. 남는 것이 B가 쥐고 있던 작업이다.
    Start-Sleep -Seconds 8
    $aDone = [int](Psql "select count(*) from simulation where simulation_id in ($(SqlList $kIds)) and status='COMPLETED'")
    $bHeld = @((Psql "select simulation_id from simulation where simulation_id in ($(SqlList $kIds)) and status <> 'COMPLETED' order by simulation_id") -split "`n" | Where-Object { $_ })
    Check "K: after lock release A finished all jobs except B's ($aDone of 8 COMPLETED)" ($aDone -eq (8 - $kB)) "(B blocked=$kB)"
    Check "K: B's $kB jobs: killed transaction rolled back (no result rows, still RUNNING SAVE_RESULT 99)" (($bHeld.Count -eq $kB) -and ((Psql "select count(*) from simulation s where simulation_id in ($(SqlList $bHeld)) and status='RUNNING' and progress=99 and current_step='SAVE_RESULT' and not exists (select 1 from simulation_result r where r.simulation_id=s.simulation_id)") -eq "$kB"))
    Check "K: B's jobs not taken over while B's lease is still valid" ((Psql "select count(*) from simulation where simulation_id in ($(SqlList $bHeld)) and lease_until > now()") -eq "$kB")
    $leaseMax = Psql "select max(lease_until) from simulation where simulation_id in ($(SqlList $bHeld))"
    $survivor = Submit $A 'AFTERKILL' 4
    Check 'K: A keeps processing new work while B is dead' ((WaitTerminal $survivor 30) -and ((OneResultEach $survivor) -eq '4'))
    $expired = $false
    for ($i = 0; $i -lt 45 -and -not $expired; $i++) {
        $expired = (Psql "select now() > '$leaseMax'::timestamptz") -eq 't'
        if (-not $expired) { Start-Sleep -Seconds 1 }
    }
    Check "K: after B's lease expired, A re-claimed B's jobs -> COMPLETED, 1 result each" ((WaitTerminal $bHeld 40) -and ((OneResultEach $bHeld) -eq "$kB"))
    $evA = @(Events 'A' $A)
    Check "K: B's jobs completed by A (A log), completion after B's lease expiry" ((@($evA | Where-Object { $bHeld -contains $_.Sim -and $_.Outcome -eq 'COMPLETED' }).Count -eq $kB) -and ((Psql "select count(*) from simulation where simulation_id in ($(SqlList $bHeld)) and updated_at > '$leaseMax'::timestamptz") -eq "$kB"))
    $stale = 0
    foreach ($s in ($snapshot -split ',')) {
        $p = $s -split ':', 2
        if ($bHeld -contains $p[0]) {
            # 죽은 B가 쥐고 있던 version으로 하는 소유자 갱신(B worker와 같은 조건): 반드시 0건
            $u = Psql "update simulation set progress = 50 where simulation_id='$($p[0])' and version=$($p[1]) and status in ('QUEUED','RUNNING') and lease_until > now()"
            if ($u -ne 'UPDATE 0') { $stale++ }
        }
    }
    Check "K: late update with B's stale version is blocked (UPDATE 0 x$kB)" ($stale -eq 0) "($stale)"
    Check 'K: attempts unchanged by re-claim (re-claim is not a retry)' ((Psql "select count(*) from simulation where simulation_id in ($(SqlList $kIds)) and attempts=0") -eq '8')

    # ================= D. App B 재시작 =================
    Compose start app-b 2>&1 | Out-Null
    Check 'D: App B restarted and healthy' (WaitHealth $B 'healthy' 90)
    $dIds = @()
    for ($i = 1; $i -le 8; $i++) {
        foreach ($c in @(@('A', $A), @('B', $B))) {
            $r = InApp $c[1] 'POST' '/api/v1/simulations' 'direct.json' ("KEY_RESTART_{0}_{1:D4}" -f $c[0], $i)
            if ($r.Code -eq '202') { $dIds += $r.Json.simulation_id }
        }
    }
    Check 'D: 16 new jobs all COMPLETED with 1 result' ((WaitTerminal $dIds 90) -and ((OneResultEach $dIds) -eq '16'))
    $ev = @(Events 'A' $A) + @(Events 'B' $B)
    $dBy = $ev | Where-Object { $dIds -contains $_.Sim -and $_.Outcome -eq 'COMPLETED' } | Group-Object App | ForEach-Object { "$($_.Name)=$($_.Count)" }
    Note ("D: COMPLETED transitions by app after restart: " + ($dBy -join ', '))
    Check 'D: both apps process the queue again' (@($dBy).Count -eq 2)
    $doneAfter = Psql $doneQuery
    Check 'D: results saved before the kill/restart are unchanged' ($doneAfter -eq $doneBefore)
    $all = @(Events 'A' $A) + @(Events 'B' $B)
    Check 'D: across the whole run no job completed twice, no I03 twice' ((@($all | Where-Object Outcome -eq 'COMPLETED' | Group-Object Sim | Where-Object Count -gt 1).Count -eq 0) -and (@($all | Where-Object Outcome -eq 'DISPATCHED' | Group-Object Sim | Where-Object Count -gt 1).Count -eq 0))
    Check 'D: DB total: every COMPLETED simulation has exactly 1 result, no orphan results' ((Psql "select (select count(*) from simulation where status='COMPLETED')||'|'||(select count(*) from simulation_result)||'|'||(select count(*) from simulation_result r where not exists (select 1 from simulation s where s.simulation_id=r.simulation_id and s.status='COMPLETED'))") -match '^(\d+)\|\1\|0$')
    $errLines = @(docker logs $A 2>&1 | ForEach-Object { "$_" } | Where-Object { $_ -match ' ERROR ' }).Count + @(docker logs $B 2>&1 | ForEach-Object { "$_" } | Where-Object { $_ -match ' ERROR ' }).Count
    Check 'D: no ERROR log lines in A/B so far' ($errLines -eq 0) "($errLines)"

    # ================= H. DB 장애 =================
    $restartsA = (docker inspect --format '{{.RestartCount}}' $A) -join ''
    $restartsB = (docker inspect --format '{{.RestartCount}}' $B) -join ''
    Compose stop db 2>&1 | Out-Null
    $down = $false
    for ($i = 0; $i -lt 40 -and -not $down; $i++) {
        $down = ((Probe $A '/actuator/health/readiness') -eq '{"status":"DOWN"}|503') -and ((Probe $B '/actuator/health/readiness') -eq '{"status":"DOWN"}|503')
        if (-not $down) { Start-Sleep -Seconds 1 }
    }
    Check 'H: DB stopped -> readiness DOWN 503 on A and B' $down
    Check 'H: DB stopped -> liveness UP on A and B' (((Probe $A '/actuator/health/liveness') -eq '{"status":"UP"}|200') -and ((Probe $B '/actuator/health/liveness') -eq '{"status":"UP"}|200'))
    Check 'H: DB stopped -> A and B unhealthy, processes kept (no restart)' ((WaitHealth $A 'unhealthy' 40) -and (WaitHealth $B 'unhealthy' 40) -and (((docker inspect --format '{{.RestartCount}}' $A) -join '') -eq $restartsA) -and (((docker inspect --format '{{.RestartCount}}' $B) -join '') -eq $restartsB))
    $x = InApp $A 'GET' "/api/v1/simulations/$($mIds[0])/result"
    Check "H: request during DB outage -> 5xx error body without internal details ($($x.Code))" (($x.Code -match '^5') -and ($x.Text -notmatch 'Exception|org\.postgresql|SQLState|jdbc:|Connection to|\bat com\.'))
    Compose start db 2>&1 | Out-Null
    Check 'H: DB back -> A and B healthy again' ((WaitHealth $A 'healthy' 90) -and (WaitHealth $B 'healthy' 90))
    Check 'H: DB back -> earlier result identical via A and B, stored results unchanged' (((InApp $A 'GET' "/api/v1/simulations/$($mIds[0])/result").Text -eq (InApp $B 'GET' "/api/v1/simulations/$($mIds[0])/result").Text) -and ((Psql $doneQuery) -eq $doneBefore))
    $all = @(Events 'A' $A) + @(Events 'B' $B)

    # ================= S. SQL 주입(테스트 전용): deadline, I03 응답 유실 =================
    WriteEnv $false
    Compose up -d --wait app app-b 2>&1 | Out-Null
    Check 'S: A and B recreated with worker OFF' ((((docker exec $A printenv WHATIF_WORKER_ENABLED) -join '') -eq 'false') -and (((docker exec $B printenv WHATIF_WORKER_ENABLED) -join '') -eq 'false'))
    PutBody 'direct.json' (Example '06_simulation_request.json')
    $sd = (InApp $A 'POST' '/api/v1/simulations' 'direct.json' 'KEY_SQL_DEADLINE_0001' 'REQ_SQL_DEADLINE').Json.simulation_id
    $se = (InApp $B 'POST' '/api/v1/simulations' 'direct.json' 'KEY_SQL_I03LOST_0001' 'REQ_SQL_I03LOST').Json.simulation_id
    Start-Sleep -Seconds 4
    Check 'S: workers OFF really idle (version 0)' ((Psql "select string_agg(version::text, ',') from simulation where simulation_id in ('$sd','$se')") -eq '0,0')
    $u = $null; $u = Psql "update simulation set created_at=now()-interval '200 seconds', updated_at=now()-interval '200 seconds', next_attempt_at=now()-interval '200 seconds', deadline_at=now()-interval '20 seconds' where simulation_id='$sd'"
    Check 'S: deadline-passed state injected' ($u -eq 'UPDATE 1') $u
    $u = $null; $u = Psql "update simulation set version=2, created_at=now()-interval '155 seconds', updated_at=now()-interval '155 seconds', next_attempt_at=now()-interval '155 seconds', deadline_at=now()+interval '25 seconds' where simulation_id='$se'"
    Check 'S: I03-lost state injected (claimed before, no ai_job_id)' ($u -eq 'UPDATE 1') $u
    WriteEnv $true
    Compose up -d --wait app app-b 2>&1 | Out-Null
    Check 'S: A and B recreated with worker ON' ((((docker exec $A printenv WHATIF_WORKER_ENABLED) -join '') -eq 'true') -and (((docker exec $B printenv WHATIF_WORKER_ENABLED) -join '') -eq 'true'))
    Check 'S: both jobs end (deadline)' (WaitTerminal @($sd, $se) 60)
    Check 'S: deadline-passed -> FAILED AI_TIMEOUT DISPATCH, no AI job, no result, first request_id kept' ((Psql "select status||'|'||failed_step||'|'||(error_jsonb->>'code')||'|'||coalesce(ai_job_id,'-')||'|'||request_id||'|'||(select count(*) from simulation_result r where r.simulation_id=s.simulation_id) from simulation s where simulation_id='$sd'") -eq 'FAILED|DISPATCH|AI_TIMEOUT|-|REQ_SQL_DEADLINE|0')
    Check 'S: I03-lost -> neither worker resent I03, FAILED AI_TIMEOUT at deadline, no result, request_id kept' ((Psql "select status||'|'||failed_step||'|'||(error_jsonb->>'code')||'|'||coalesce(ai_job_id,'-')||'|'||(attempts>0)||'|'||request_id||'|'||(select count(*) from simulation_result r where r.simulation_id=s.simulation_id) from simulation s where simulation_id='$se'") -eq 'FAILED|DISPATCH|AI_TIMEOUT|-|true|REQ_SQL_I03LOST|0')
    $evS = @(Events 'A' $A) + @(Events 'B' $B) | Where-Object { $_.Sim -in @($sd, $se) }
    $deferBy = $evS | Where-Object { $_.Sim -eq $se -and $_.Outcome -eq 'DISPATCH_DEFERRED' } | Group-Object App | ForEach-Object { "$($_.Name)=$($_.Count)" }
    Note ("S: I03-lost job deferred by: " + ($deferBy -join ', '))
    Check 'S: no DISPATCHED/COMPLETED for the two jobs in either app log' (@($evS | Where-Object { $_.Outcome -in 'DISPATCHED', 'COMPLETED' }).Count -eq 0)
    foreach ($sid in @($sd, $se)) {
        $p8 = InApp $B 'GET' "/api/v1/simulations/$sid/result"
        $p7 = InApp $A 'GET' "/api/v1/simulations/$sid/status"
        Check "S: $sid P08 500 SIMULATION_FAILED (no result published), P07 AI_TIMEOUT, no internal text" (($p8.Code -eq '500') -and ($p8.Json.error.code -eq 'SIMULATION_FAILED') -and ($p7.Json.error.code -eq 'AI_TIMEOUT') -and (($p8.Text + $p7.Text) -notmatch 'Exception|org\.postgresql|SQLState|jdbc:|\bat com\.')) "P08 $($p8.Code) $($p8.Text) / P07 $($p7.Code) $($p7.Text)"
    }

    # ================= L. 로그 =================
    $leak = @(docker logs $A 2>&1) + @(docker logs $B 2>&1) + @(docker logs $DB 2>&1) | ForEach-Object { "$_" } | Where-Object { $_ -match [regex]::Escape($password) }
    Check 'L: DB password never appears in A/B/DB logs' ($leak.Count -eq 0)
}
finally {
    Get-Job | Remove-Job -Force -ErrorAction SilentlyContinue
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
Write-Host "TOTAL: $passes passed, $failures failed"
Write-Host ($(if ($failures -eq 0) { 'RESULT: SUCCESS' } else { "RESULT: FAILURE ($failures failed)" }))
exit $(if ($failures -eq 0) { 0 } else { 1 })
