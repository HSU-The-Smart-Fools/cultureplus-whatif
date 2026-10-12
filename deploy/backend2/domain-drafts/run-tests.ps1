<#
.SYNOPSIS
    Compiles and tests the Backend2 domain drafts with the JDK only (no Gradle, no JUnit).

.DESCRIPTION
    Requires JDK 21 (javac/java on PATH, or JAVA_HOME). Compiles src/main and src/test with
    --release 21 -Xlint:all -Werror into a temporary directory outside the repository, runs
    cultureplus.simulation.domain.DomainTestMain with assertions enabled, then deletes the
    temporary directory. Exit code is 0 only when compilation and every test succeed.

.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File deploy\backend2\domain-drafts\run-tests.ps1
#>
[CmdletBinding()]
param()

Set-StrictMode -Version 2.0
$ErrorActionPreference = 'Stop'

function Resolve-JdkTool([string]$Name) {
    if ($env:JAVA_HOME) {
        $candidate = Join-Path $env:JAVA_HOME ('bin\' + $Name + '.exe')
        if (Test-Path -LiteralPath $candidate) { return $candidate }
    }
    $cmd = Get-Command $Name -ErrorAction SilentlyContinue
    if ($null -eq $cmd) { throw "$Name not found (install JDK 21 or set JAVA_HOME)" }
    return $cmd.Source
}

$root = $PSScriptRoot
$outDir = Join-Path ([System.IO.Path]::GetTempPath()) ('b2-domain-' + [guid]::NewGuid().ToString('N').Substring(0, 12))
$exitCode = 1
$previousEncoding = $null
try {
    try {
        $previousEncoding = [Console]::OutputEncoding
        [Console]::OutputEncoding = [System.Text.Encoding]::UTF8
    } catch {
        $previousEncoding = $null
    }

    $javac = Resolve-JdkTool 'javac'
    $java = Resolve-JdkTool 'java'
    $versionText = (& $javac -version 2>&1 | Out-String).Trim()
    Write-Host ('JDK: ' + $versionText)
    if ($versionText -notmatch 'javac (\d+)') { throw "cannot read javac version: $versionText" }
    if ([int]$Matches[1] -lt 21) { throw "JDK 21 or later is required, found $versionText" }

    $sources = @(Get-ChildItem -LiteralPath (Join-Path $root 'src') -Recurse -Filter '*.java' | ForEach-Object { $_.FullName })
    if ($sources.Count -eq 0) { throw 'no Java sources found' }
    $null = New-Item -ItemType Directory -Path $outDir
    $argFile = Join-Path $outDir 'sources.txt'
    # javac @argfile: quote paths and use forward slashes so backslashes are not treated as escapes
    $quoted = $sources | ForEach-Object { '"' + ($_ -replace '\\', '/') + '"' }
    [System.IO.File]::WriteAllLines($argFile, [string[]]$quoted)

    Write-Host ('Compiling ' + $sources.Count + ' source files (--release 21 -Xlint:all -Werror)')
    & $javac --release 21 -encoding UTF-8 -Xlint:all -Werror -d (Join-Path $outDir 'classes') ('@' + $argFile)
    if ($LASTEXITCODE -ne 0) { throw "compilation failed (javac exit $LASTEXITCODE)" }

    & $java -ea '-Dstdout.encoding=UTF-8' -cp (Join-Path $outDir 'classes') cultureplus.simulation.domain.DomainTestMain
    $exitCode = $LASTEXITCODE
    if ($exitCode -ne 0) { Write-Host "tests failed (exit $exitCode)" -ForegroundColor Red }
} catch {
    Write-Host ('ERROR: ' + $_.Exception.Message) -ForegroundColor Red
    $exitCode = 1
} finally {
    if (Test-Path -LiteralPath $outDir) { Remove-Item -LiteralPath $outDir -Recurse -Force -ErrorAction SilentlyContinue }
    if ($null -ne $previousEncoding) {
        try { [Console]::OutputEncoding = $previousEncoding } catch { }
    }
}
exit $exitCode
