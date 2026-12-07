[CmdletBinding()]
param(
    [string]$OutputDir
)

$ErrorActionPreference = 'Stop'

$RepoRoot = Split-Path -Parent $PSScriptRoot
Set-Location $RepoRoot

$DockerEnvFile = Join-Path $RepoRoot 'infra\docker\.env'
if (-not (Test-Path $DockerEnvFile)) {
    throw "Missing $DockerEnvFile. Start local infrastructure first with scripts/start-local.ps1."
}

$pgUser = 'geopulse'
$pgDb = 'geopulse'
foreach ($line in Get-Content $DockerEnvFile) {
    $trimmed = $line.Trim()
    if ($trimmed -match '^POSTGRES_USER=(.+)$') { $pgUser = $Matches[1].Trim() }
    if ($trimmed -match '^POSTGRES_DB=(.+)$') { $pgDb = $Matches[1].Trim() }
}

$BackupRoot = if ($OutputDir) { $OutputDir } else { Join-Path $RepoRoot 'backups' }
New-Item -ItemType Directory -Force -Path $BackupRoot | Out-Null

$prevErr = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
$health = docker inspect --format '{{.State.Health.Status}}' geopulse-postgres 2>$null
$inspectExit = $LASTEXITCODE
$ErrorActionPreference = $prevErr
if ($inspectExit -ne 0 -or $health -ne 'healthy') {
    throw 'Local PostgreSQL container geopulse-postgres is not running/healthy. Start it with scripts/start-local.ps1.'
}

$stamp = Get-Date -Format 'yyyyMMdd_HHmmss'
$candidate = Join-Path $BackupRoot "geopulse_${stamp}.sql"
$counter = 1
while (Test-Path $candidate) {
    $candidate = Join-Path $BackupRoot "geopulse_${stamp}_${counter}.sql"
    $counter++
}

Write-Host "Creating timestamped PostgreSQL backup ($pgDb) -> $candidate ..." -ForegroundColor Cyan
$containerTmp = "/tmp/geopulse_backup_${stamp}.sql"
docker exec geopulse-postgres pg_dump -U $pgUser -d $pgDb --clean --if-exists --no-owner --no-privileges -f $containerTmp
if ($LASTEXITCODE -ne 0) {
    docker exec geopulse-postgres rm -f $containerTmp 2>$null | Out-Null
    throw 'pg_dump failed while backing up local PostgreSQL database.'
}

docker cp "geopulse-postgres:$containerTmp" $candidate
$cpExit = $LASTEXITCODE
docker exec geopulse-postgres rm -f $containerTmp 2>$null | Out-Null
if ($cpExit -ne 0) {
    Remove-Item $candidate -Force -ErrorAction SilentlyContinue
    throw 'Failed copying backup file out of PostgreSQL container.'
}

$info = Get-Item $candidate
if ($info.Length -le 0) {
    throw "Backup file $candidate is empty (0 bytes)."
}

Write-Host "Backup verified: $($info.FullName) ($($info.Length) bytes)" -ForegroundColor Green
