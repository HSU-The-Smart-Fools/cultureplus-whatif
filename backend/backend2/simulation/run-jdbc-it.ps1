# Backend2 DB 통합 테스트 러너.
#   :simulation:jdbcIntegrationTest (@Tag("jdbc-it")) — JDBC Repository·worker
#   :app:appIntegrationTest         (@Tag("app-it"))  — 실제 앱 HTTP(P05 등)
#
# 필요: Windows PowerShell 5.1 이상, Docker Desktop(실행 중), JDK 21(Gradle toolchain).
# 사용(저장소 루트에서):
#   powershell -NoProfile -ExecutionPolicy Bypass -File backend\backend2\simulation\run-jdbc-it.ps1
#   한쪽만: ... -Tasks ':simulation:jdbcIntegrationTest'
#
# 동작:
#   1. 고유 이름(cp-b2-jdbcit-<random>)의 일회용 PostgreSQL 16 컨테이너 생성. tmpfs(볼륨 없음), 127.0.0.1 임의 포트만 공개,
#      비밀번호는 실행마다 무작위로 만들고 파일에 쓰지 않는다.
#   2. WHATIF_IT_DB_URL/USER/PASSWORD를 이 프로세스에만 설정하고 Gradle 태스크를 순서대로 실행.
#      jdbc-it는 Flyway로 B1(b1/) + B2(b2/) 마이그레이션 5개를 적용한 뒤 Repository를 검증하고 테이블을 비운다.
#      app-it는 앱을 임의 포트로 띄워(같은 Flyway 적용 확인) HTTP로 시험한다.
#   3. 성공 여부와 관계없이 finally에서 컨테이너 삭제.
# 종료 코드: 0 = 전체 통과, 그 외 = 실패.
# 로컬 개발 DB와 기존 컨테이너·볼륨은 사용하거나 변경하지 않는다.
# 비정상 종료로 컨테이너가 남았다면: docker ps -a --filter label=cultureplus.backend2.jdbcit=true
param(
    [string]$Image = 'postgres:16-alpine',
    [int]$ReadyTimeoutSec = 90,
    [string[]]$Tasks = @(':simulation:jdbcIntegrationTest', ':app:appIntegrationTest')
)
$ErrorActionPreference = 'Stop'
$backendDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$name = 'cp-b2-jdbcit-' + [guid]::NewGuid().ToString('N').Substring(0, 12)
$password = [guid]::NewGuid().ToString('N')
$exitCode = 1
$previousManagementPort = $env:MANAGEMENT_PORT
$previousIsolated = $env:WHATIF_PHASE4A_ISOLATED
try {
    docker run -d --rm --name $name --label cultureplus.backend2.jdbcit=true `
        -e POSTGRES_DB=whatif_it -e POSTGRES_USER=whatif_it -e "POSTGRES_PASSWORD=$password" `
        -p 127.0.0.1::5432 --tmpfs /var/lib/postgresql/data $Image | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "docker run failed" }
    $port = ((docker port $name 5432/tcp) -split ':')[-1]

    $ready = $false
    $deadline = (Get-Date).AddSeconds($ReadyTimeoutSec)
    while ((Get-Date) -lt $deadline) {
        # 초기화 중 임시 서버(소켓 전용)가 아니라 TCP 서버가 뜬 뒤를 기다린다.
        docker exec $name pg_isready -h 127.0.0.1 -U whatif_it -d whatif_it 2>$null | Out-Null
        if ($LASTEXITCODE -eq 0) { $ready = $true; break }
        Start-Sleep -Seconds 1
    }
    if (-not $ready) { throw "PostgreSQL not ready within $ReadyTimeoutSec s" }
    Write-Host "container $name ready on 127.0.0.1:$port ($(docker exec $name psql -U whatif_it -d whatif_it -Atc 'show server_version'))"

    $env:WHATIF_IT_DB_URL = "jdbc:postgresql://127.0.0.1:$port/whatif_it"
    $env:WHATIF_IT_DB_USER = 'whatif_it'
    $env:WHATIF_IT_DB_PASSWORD = $password
    $env:WHATIF_PHASE4A_ISOLATED = 'true'
    $env:MANAGEMENT_PORT = '0'
    Push-Location $backendDir
    try {
        & .\gradlew.bat @Tasks --continue --console=plain
        $exitCode = $LASTEXITCODE
    }
    finally {
        Pop-Location
    }
}
finally {
    Remove-Item Env:WHATIF_IT_DB_URL, Env:WHATIF_IT_DB_USER, Env:WHATIF_IT_DB_PASSWORD -ErrorAction SilentlyContinue
    $env:WHATIF_PHASE4A_ISOLATED = $previousIsolated
    $env:MANAGEMENT_PORT = $previousManagementPort
    docker rm -f $name 2>$null | Out-Null
    $left = docker ps -a -q --filter "name=$name"
    if ($left) { Write-Host "cleanup FAILED: container $name still exists"; $exitCode = 1 }
    else { Write-Host "cleanup: test container $name removed" }
}
Write-Host ($(if ($exitCode -eq 0) { 'RESULT: SUCCESS' } else { "RESULT: FAILURE (exit $exitCode)" }))
exit $exitCode
