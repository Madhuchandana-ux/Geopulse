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

if ($StopContainers) {
    Write-Host '[2/2] Stopping Docker Compose infrastructure (volumes preserved)...' -ForegroundColor Cyan
    $composeFile = Join-Path $RepoRoot 'infra\docker\docker-compose.yml'
    $dockerEnvFile = Join-Path $RepoRoot 'infra\docker\.env'
    if (Test-Path $dockerEnvFile) {
        docker compose -f $composeFile --env-file $dockerEnvFile stop
    } else {
        docker compose -f $composeFile stop
    }
} else {
    Write-Host '[2/2] Docker infrastructure left running cleanly (volumes intact).' -ForegroundColor Green
    Write-Host '      Pass -StopContainers if you also want to pause PostgreSQL, Redis, and Kafka containers.' -ForegroundColor DarkGray
}

Write-Host 'GeoPulse local processes stopped safely.' -ForegroundColor Green
