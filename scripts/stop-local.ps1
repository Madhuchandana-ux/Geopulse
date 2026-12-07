[CmdletBinding()]
param(
    [switch]$StopContainers
)

$ErrorActionPreference = 'Stop'

$RepoRoot = Split-Path -Parent $PSScriptRoot
Set-Location $RepoRoot
$LocalDir = Join-Path $RepoRoot '.geopulse-local'

function Stop-TrackedPid {
    param(
        [string]$Label,
        [string]$PidFile
    )
    if (-not (Test-Path $PidFile)) {
        Write-Host "  - $Label : no tracked PID file ($PidFile)." -ForegroundColor DarkGray
        return
    }
    $raw = (Get-Content $PidFile -ErrorAction SilentlyContinue | Select-Object -First 1)
    if ($raw -match '^\d+$') {
        $targetPid = [int]$raw
        $proc = Get-Process -Id $targetPid -ErrorAction SilentlyContinue
        if ($proc) {
            Write-Host "  - Stopping $Label (PID $targetPid)..." -ForegroundColor Cyan
            & taskkill /PID $targetPid /T /F *> $null
        } else {
            Write-Host "  - $Label (PID $targetPid) already exited." -ForegroundColor DarkGray
        }
    }
    Remove-Item $PidFile -Force -ErrorAction SilentlyContinue
}

Write-Host '[1/2] Stopping GeoPulse local application processes...' -ForegroundColor Cyan
Stop-TrackedPid -Label 'React/Vite frontend' -PidFile (Join-Path $LocalDir 'frontend.pid')
Stop-TrackedPid -Label 'Spring Boot backend' -PidFile (Join-Path $LocalDir 'backend.pid')

# Clean any orphaned GeoPulse API/Vite processes from prior closed terminals
$orphans = Get-CimInstance Win32_Process -ErrorAction SilentlyContinue | Where-Object {
    $_.CommandLine -and (
        ($_.CommandLine -like '*services\api\target\api-0.1.0-SNAPSHOT.jar*') -or
        (($_.CommandLine -like '*GeoPulse*') -and ($_.CommandLine -like '*--port 5173 --strictPort*'))
    )
}
foreach ($op in $orphans) {
    Write-Host "  - Stopping leftover GeoPulse process (PID $($op.ProcessId))..." -ForegroundColor Yellow
    & taskkill /PID $($op.ProcessId) /T /F *> $null
}

if ($StopContainers) {
    Write-Host '[2/2] Stopping Docker Compose infrastructure (volumes preserved)...' -ForegroundColor Cyan
    $composeFile = Join-Path $RepoRoot 'infra\docker\docker-compose.yml'
    $dockerEnvFile = Join-Path $RepoRoot 'infra\docker\.env'
    $prevErr = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    if (Test-Path $dockerEnvFile) {
        docker compose -f $composeFile --env-file $dockerEnvFile stop
    } else {
        docker compose -f $composeFile stop
    }
    $ErrorActionPreference = $prevErr
} else {
    Write-Host '[2/2] Docker infrastructure left running cleanly (volumes intact).' -ForegroundColor Green
    Write-Host '      Pass -StopContainers if you also want to pause PostgreSQL, Redis, and Kafka containers.' -ForegroundColor DarkGray
}

Write-Host 'GeoPulse local processes stopped safely.' -ForegroundColor Green
