[CmdletBinding()]
param(
    [string]$BackupFile,
    [switch]$Latest,
    [switch]$Force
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

if (-not $BackupFile) {
    if ($Latest) {
        $latestItem = Get-ChildItem (Join-Path $RepoRoot 'backups') -Filter '*.sql' -ErrorAction SilentlyContinue |
            Sort-Object LastWriteTime -Descending |
            Select-Object -First 1
        if (-not $latestItem) {
            throw 'No .sql backup files found in backups/. Run scripts/backup-db.ps1 first.'
        }
        $BackupFile = $latestItem.FullName
    } else {
        throw 'Specify -BackupFile <path> or pass -Latest to restore the newest file in backups/.'
    }
}

$resolved = (Resolve-Path $BackupFile).Path
$info = Get-Item $resolved
if ($info.Length -le 0) {
    throw "Backup file $resolved is empty."
}

$prevErr = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
$health = docker inspect --format '{{.State.Health.Status}}' geopulse-postgres 2>$null
$inspectExit = $LASTEXITCODE
$ErrorActionPreference = $prevErr
if ($inspectExit -ne 0 -or $health -ne 'healthy') {
    throw 'Local PostgreSQL container geopulse-postgres is not running/healthy.'
}

if (-not $Force) {
    $confirm = Read-Host "Restore '$($info.Name)' into LOCAL database '$pgDb' in geopulse-postgres? Type YES to continue"
    if ($confirm -ne 'YES') {
        Write-Host 'Restore cancelled cleanly.' -ForegroundColor Yellow
        return
    }
}

Write-Host "Restoring $($info.Name) ($($info.Length) bytes) into local geopulse-postgres ($pgDb)..." -ForegroundColor Cyan
Get-Content -Raw -Path $resolved | docker exec -i geopulse-postgres psql -v ON_ERROR_STOP=1 -U $pgUser -d $pgDb | Out-Null
if ($LASTEXITCODE -ne 0) {
    throw 'PostgreSQL restore failed.'
}

Write-Host 'Verifying restored table counts:' -ForegroundColor Green
docker exec geopulse-postgres psql -U $pgUser -d $pgDb -c "SELECT 'users' AS tbl, COUNT(*) FROM users UNION ALL SELECT 'provider_profiles', COUNT(*) FROM provider_profiles UNION ALL SELECT 'bookings', COUNT(*) FROM bookings UNION ALL SELECT 'outbox_events', COUNT(*) FROM outbox_events;"
