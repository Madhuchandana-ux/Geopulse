[CmdletBinding()]
param(
    [switch]$Rebuild,
    [switch]$NoDemoSeed
)

$ErrorActionPreference = 'Stop'

$RepoRoot = Split-Path -Parent $PSScriptRoot
Set-Location $RepoRoot

$LocalDir = Join-Path $RepoRoot '.geopulse-local'
New-Item -ItemType Directory -Force -Path $LocalDir | Out-Null

$DockerEnvFile = Join-Path $RepoRoot 'infra\docker\.env'
$DockerEnvExample = Join-Path $RepoRoot 'infra\docker\.env.example'
$LocalAppEnvFile = Join-Path $RepoRoot '.env.local'

function New-RandomToken {
    param([int]$Bytes = 24)
    $buf = New-Object byte[] $Bytes
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        $rng.GetBytes($buf)
    }
    finally {
        $rng.Dispose()
    }
    return ($buf | ForEach-Object { $_.ToString('x2') }) -join ''
}

function Read-EnvMap {
    param([string]$Path)
    $map = @{}
    if (-not (Test-Path $Path)) { return $map }
    foreach ($line in Get-Content $Path) {
        $trimmed = $line.Trim()
        if ($trimmed -eq '' -or $trimmed.StartsWith('#')) { continue }
        $idx = $trimmed.IndexOf('=')
        if ($idx -lt 1) { continue }
        $k = $trimmed.Substring(0, $idx).Trim()
        $v = $trimmed.Substring($idx + 1).Trim()
        $map[$k] = $v
    }
    return $map
}

function Test-PortListening {
    param([int]$Port)
    return [bool](Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1)
}

Write-Host '[1/6] Checking local prerequisites (Docker Desktop, Java 21, Node.js, npm)...' -ForegroundColor Cyan
if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
    throw 'Docker CLI not found. Install Docker Desktop from https://www.docker.com/products/docker-desktop/ and start it before running .\scripts\start-local.ps1.'
}
$prevErr = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
docker info *> $null
$dockerExit = $LASTEXITCODE
docker compose version *> $null
$composeExit = $LASTEXITCODE
$ErrorActionPreference = $prevErr
if ($dockerExit -ne 0) {
    throw 'Docker Desktop is not running or inaccessible. Start Docker Desktop, wait until the engine reports ready, and re-run .\scripts\start-local.ps1.'
}
if ($composeExit -ne 0) {
    throw 'Docker Compose v2 plugin is unavailable. Ensure Docker Desktop includes Docker Compose v2.'
}

if (-not (Get-Command node -ErrorAction SilentlyContinue) -or -not (Get-Command npm -ErrorAction SilentlyContinue)) {
    throw 'Node.js / npm not found. Install Node.js 20+ (https://nodejs.org/) before running .\scripts\start-local.ps1.'
}

if (-not (Test-Path $DockerEnvFile)) {
    Write-Host 'Creating infra/docker/.env from .env.example with local credentials...' -ForegroundColor Yellow
    $template = Get-Content $DockerEnvExample -Raw
    $template = $template.Replace('CHANGE_ME_LOCAL_DB_PASSWORD', "gp_$(New-RandomToken -Bytes 12)")
    $template = $template.Replace('CHANGE_ME_LOCAL_GRAFANA_PASSWORD', "gp_graf_$(New-RandomToken -Bytes 8)")
    Set-Content -Path $DockerEnvFile -Value $template -Encoding UTF8
}

$dockerEnv = Read-EnvMap $DockerEnvFile
$pgUser = if ($dockerEnv['POSTGRES_USER']) { $dockerEnv['POSTGRES_USER'] } else { 'geopulse' }
$pgDb = if ($dockerEnv['POSTGRES_DB']) { $dockerEnv['POSTGRES_DB'] } else { 'geopulse' }
$pgPass = $dockerEnv['POSTGRES_PASSWORD']
$pgPort = if ($dockerEnv['POSTGRES_PORT']) { $dockerEnv['POSTGRES_PORT'] } else { '5432' }
$redisPort = if ($dockerEnv['REDIS_PORT']) { $dockerEnv['REDIS_PORT'] } else { '6379' }
$kafkaPort = if ($dockerEnv['KAFKA_PORT']) { $dockerEnv['KAFKA_PORT'] } else { '9092' }

if (-not (Test-Path $LocalAppEnvFile)) {
    Write-Host 'Creating gitignored .env.local for local backend & interview demo accounts...' -ForegroundColor Yellow
    $jwtSecret = New-RandomToken -Bytes 32
    $demoPass = "GeoPulseDemo!$(New-RandomToken -Bytes 4)"
    @(
        '# Local GeoPulse runtime & interview demo credentials (gitignored)'
        'APP_PORT=8080'
        'CORS_ALLOWED_ORIGINS=http://localhost:5173,http://127.0.0.1:5173'
        "JWT_SECRET=$jwtSecret"
        'BOOTSTRAP_ADMIN_EMAIL=admin@geopulse.local'
        "BOOTSTRAP_ADMIN_PASSWORD=$demoPass"
        'BOOTSTRAP_ADMIN_FULL_NAME=GeoPulse Demo Admin'
        "GEOPULSE_DEMO_PASSWORD=$demoPass"
    ) | Set-Content -Path $LocalAppEnvFile -Encoding UTF8
}

$appEnv = Read-EnvMap $LocalAppEnvFile

Write-Host '[2/6] Starting PostgreSQL, Redis, and Kafka (KRaft) via Docker Compose...' -ForegroundColor Cyan
$composeFile = Join-Path $RepoRoot 'infra\docker\docker-compose.yml'
docker compose -f $composeFile --env-file $DockerEnvFile up -d postgres redis kafka kafka-init
if ($LASTEXITCODE -ne 0) {
    throw 'Failed to start Docker Compose services.'
}

Write-Host '[3/6] Waiting for PostgreSQL, Redis, and Kafka healthchecks...' -ForegroundColor Cyan
$containers = @('geopulse-postgres', 'geopulse-redis', 'geopulse-kafka')
$prevErr = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
foreach ($c in $containers) {
    $healthy = $false
    for ($i = 0; $i -lt 45; $i++) {
        $status = (docker inspect --format '{{.State.Health.Status}}' $c 2>$null)
        if ($LASTEXITCODE -eq 0 -and $status -eq 'healthy') {
            $healthy = $true
            break
        }
        Start-Sleep -Seconds 2
    }
    if (-not $healthy) {
        $ErrorActionPreference = $prevErr
        throw "Container $c did not become healthy in time. Run 'docker logs $c' to inspect."
    }
    Write-Host "  - $c : healthy" -ForegroundColor Green
}

$initDone = $false
for ($i = 0; $i -lt 20; $i++) {
    $initState = docker inspect --format '{{.State.Status}}:{{.State.ExitCode}}' geopulse-kafka-init 2>$null
    if ($LASTEXITCODE -eq 0 -and $initState -eq 'exited:0') {
        $initDone = $true
        break
    }
    Start-Sleep -Seconds 1
}
$ErrorActionPreference = $prevErr
if ($initDone) {
    Write-Host '  - geopulse-kafka-init : topics initialized (exit 0)' -ForegroundColor Green
}

# Resolve Java 21
if (-not $env:JAVA_HOME -or -not (Test-Path (Join-Path $env:JAVA_HOME 'bin\java.exe'))) {
    $adoptium = Get-ChildItem 'C:\Program Files\Eclipse Adoptium' -Directory -ErrorAction SilentlyContinue |
        Where-Object { $_.Name -like 'jdk-21*' } |
        Sort-Object Name -Descending |
        Select-Object -First 1
    if ($adoptium) {
        $env:JAVA_HOME = $adoptium.FullName
    }
}
$javaExe = if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME 'bin\java.exe'))) {
    Join-Path $env:JAVA_HOME 'bin\java.exe'
} else {
    $cmdJava = Get-Command java -ErrorAction SilentlyContinue
    if (-not $cmdJava) {
        throw 'Java 21 not found. Install Eclipse Adoptium JDK 21 and set JAVA_HOME before running .\scripts\start-local.ps1.'
    }
    $cmdJava.Source
}

$prevErr = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
$javaVerOutput = (& $javaExe -version 2>&1) | Out-String
$ErrorActionPreference = $prevErr
if ($javaVerOutput -match 'version "(\d+)') {
    $javaMajor = [int]$Matches[1]
    if ($javaMajor -lt 21) {
        throw "Java 21+ is required (found Java $javaMajor at $javaExe). Install JDK 21 and set JAVA_HOME."
    }
}

# Resolve backend JAR and rebuild cleanly when source or pom changed
$apiDir = Join-Path $RepoRoot 'services\api'
$jarPath = Join-Path $apiDir 'target\api-0.1.0-SNAPSHOT.jar'
$needsBuild = $Rebuild -or -not (Test-Path $jarPath)
if (-not $needsBuild) {
    $jarTime = (Get-Item $jarPath).LastWriteTimeUtc
    $newerSource = Get-ChildItem -Path (Join-Path $apiDir 'src'), (Join-Path $apiDir 'pom.xml') -Recurse -File |
        Where-Object { $_.LastWriteTimeUtc -gt $jarTime } |
        Select-Object -First 1
    if ($newerSource) {
        Write-Host "[4/6] Backend sources updated since last build ($($newerSource.Name)); rebuilding JAR..." -ForegroundColor Cyan
        $needsBuild = $true
    }
}
if ($needsBuild) {
    Write-Host '[4/6] Building Spring Boot backend JAR...' -ForegroundColor Cyan
    Push-Location $apiDir
    try {
        & .\mvnw.cmd -o -B -DskipTests package
        if ($LASTEXITCODE -ne 0) {
            Write-Host '  - Offline Maven cache miss; retrying online package build...' -ForegroundColor Yellow
            & .\mvnw.cmd -B -DskipTests package
            if ($LASTEXITCODE -ne 0) { throw 'Backend Maven package failed.' }
        }
        if (Test-Path $jarPath) {
            # Spring Boot repackage writes a reproducible 1980-02-01 timestamp unless updated
            (Get-Item $jarPath).LastWriteTimeUtc = [DateTime]::UtcNow
        }
    }
    finally {
        Pop-Location
    }
}

$apiPort = if ($appEnv['APP_PORT']) { [int]$appEnv['APP_PORT'] } else { 8080 }

if (Test-PortListening -Port $apiPort) {
    try {
        $existingHealth = Invoke-RestMethod -Uri "http://127.0.0.1:$apiPort/actuator/health" -Method Get -TimeoutSec 2
        if ($existingHealth.status -eq 'UP') {
            Write-Host "[4/6] GeoPulse backend already healthy on port $apiPort; reusing existing process." -ForegroundColor Yellow
        } else {
            throw "Port $apiPort is occupied but health status is '$($existingHealth.status)'. Stop it via .\scripts\stop-local.ps1."
        }
    } catch {
        throw "Port $apiPort is already in use by another process that is not a healthy GeoPulse backend. Free port $apiPort or change APP_PORT in .env.local."
    }
} else {
    Write-Host "[4/6] Starting Spring Boot API on http://localhost:$apiPort..." -ForegroundColor Cyan
    # Isolate local process from any cloud/Railway variables in the caller shell
    foreach ($cloudVar in @('PGHOST', 'PGPORT', 'PGDATABASE', 'PGUSER', 'PGPASSWORD', 'REDISHOST', 'REDISPORT', 'REDISPASSWORD', 'DATABASE_URL', 'SPRING_APPLICATION_JSON', 'SPRING_KAFKA_PROPERTIES_SASL_JAAS_CONFIG')) {
        Remove-Item "Env:$cloudVar" -ErrorAction SilentlyContinue
    }
    $env:APP_PORT = "$apiPort"
    $env:SPRING_PROFILES_ACTIVE = if ($NoDemoSeed) { 'default' } else { 'default,demo' }
    $env:DB_HOST = 'localhost'
    $env:DB_PORT = "$pgPort"
    $env:DB_NAME = $pgDb
    $env:DB_USERNAME = $pgUser
    $env:DB_PASSWORD = $pgPass
    $env:DB_SSLMODE = 'disable'
    $env:REDIS_HOST = 'localhost'
    $env:REDIS_PORT = "$redisPort"
    $env:REDIS_PASSWORD = ''
    $env:REDIS_SSL = 'false'
    $env:KAFKA_BOOTSTRAP_SERVERS = "localhost:$kafkaPort"
    $env:KAFKA_SECURITY_PROTOCOL = 'PLAINTEXT'
    $env:KAFKA_LISTENER_AUTO_STARTUP = 'true'
    $env:JWT_SECRET = if ($appEnv['JWT_SECRET']) { $appEnv['JWT_SECRET'] } else { New-RandomToken -Bytes 32 }
    $env:CORS_ALLOWED_ORIGINS = if ($appEnv['CORS_ALLOWED_ORIGINS']) { $appEnv['CORS_ALLOWED_ORIGINS'] } else { 'http://localhost:5173,http://127.0.0.1:5173' }
    $env:AUTH_COOKIE_SECURE = 'false'
    $env:AUTH_COOKIE_SAME_SITE = 'Lax'
    $env:BOOTSTRAP_ADMIN_EMAIL = if ($appEnv['BOOTSTRAP_ADMIN_EMAIL']) { $appEnv['BOOTSTRAP_ADMIN_EMAIL'] } else { 'admin@geopulse.local' }
    $env:BOOTSTRAP_ADMIN_PASSWORD = $appEnv['BOOTSTRAP_ADMIN_PASSWORD']
    $env:BOOTSTRAP_ADMIN_FULL_NAME = if ($appEnv['BOOTSTRAP_ADMIN_FULL_NAME']) { $appEnv['BOOTSTRAP_ADMIN_FULL_NAME'] } else { 'GeoPulse Demo Admin' }
    $env:GEOPULSE_DEMO_PASSWORD = $appEnv['GEOPULSE_DEMO_PASSWORD']

    $backendOut = Join-Path $LocalDir 'backend.out.log'
    $backendErr = Join-Path $LocalDir 'backend.err.log'
    $backendProc = Start-Process -FilePath $javaExe -ArgumentList '-jar', $jarPath `
        -WorkingDirectory $apiDir -PassThru -WindowStyle Hidden `
        -RedirectStandardOutput $backendOut -RedirectStandardError $backendErr
    Set-Content -Path (Join-Path $LocalDir 'backend.pid') -Value $backendProc.Id -Encoding ASCII

    $apiReady = $false
    for ($i = 0; $i -lt 60; $i++) {
        if ($backendProc.HasExited) {
            throw "Backend process exited early (code $($backendProc.ExitCode)). Inspect $backendOut and $backendErr."
        }
        try {
            $h = Invoke-RestMethod -Uri "http://127.0.0.1:$apiPort/actuator/health" -Method Get -TimeoutSec 2
            if ($h.status -eq 'UP') {
                $apiReady = $true
                break
            }
        } catch {}
        Start-Sleep -Seconds 1
    }
    if (-not $apiReady) {
        throw "Backend did not become UP within 60s. Check $backendOut."
    }
}

$webDir = Join-Path $RepoRoot 'apps\web'
if (-not (Test-Path (Join-Path $webDir 'node_modules'))) {
    Write-Host '[5/6] Installing frontend dependencies (node_modules missing)...' -ForegroundColor Cyan
    Push-Location $webDir
    try {
        npm install
        if ($LASTEXITCODE -ne 0) { throw 'Frontend npm install failed.' }
    }
    finally {
        Pop-Location
    }
}

if (Test-PortListening -Port 5173) {
    try {
        $existingWeb = Invoke-WebRequest -Uri 'http://localhost:5173' -Method Get -UseBasicParsing -TimeoutSec 2
        if ($existingWeb.StatusCode -eq 200 -and $existingWeb.Content -match 'GeoPulse') {
            Write-Host '[5/6] GeoPulse frontend already running on http://localhost:5173; reusing existing process.' -ForegroundColor Yellow
        } else {
            throw 'Port 5173 is occupied by a non-GeoPulse process. Stop that process or run .\scripts\stop-local.ps1.'
        }
    } catch {
        throw 'Port 5173 is already in use by another application. Free port 5173 and re-run .\scripts\start-local.ps1.'
    }
} else {
    Write-Host '[5/6] Starting React/Vite frontend on http://localhost:5173...' -ForegroundColor Cyan
    # Force Vite local proxy mode even if caller shell had hosted VITE_* env vars set
    $env:VITE_API_BASE_URL = '/api/v1'
    $env:VITE_WS_URL = '/ws'
    $env:VITE_API_PROXY_TARGET = "http://localhost:$apiPort"

    $frontendOut = Join-Path $LocalDir 'frontend.out.log'
    $frontendErr = Join-Path $LocalDir 'frontend.err.log'
    $viteProc = Start-Process -FilePath 'cmd.exe' `
        -ArgumentList '/c', 'npm run dev -- --host --port 5173 --strictPort' `
        -WorkingDirectory $webDir -PassThru -WindowStyle Hidden `
        -RedirectStandardOutput $frontendOut -RedirectStandardError $frontendErr
    Set-Content -Path (Join-Path $LocalDir 'frontend.pid') -Value $viteProc.Id -Encoding ASCII

    $webReady = $false
    for ($i = 0; $i -lt 30; $i++) {
        if ($viteProc.HasExited) {
            throw "Frontend dev server exited early (code $($viteProc.ExitCode)). Inspect $frontendOut and $frontendErr."
        }
        try {
            $res = Invoke-WebRequest -Uri 'http://localhost:5173' -Method Get -UseBasicParsing -TimeoutSec 2
            if ($res.StatusCode -eq 200) {
                $webReady = $true
                break
            }
        } catch {}
        Start-Sleep -Seconds 1
    }
    if (-not $webReady) {
        throw "Frontend dev server did not respond on http://localhost:5173 within 30s. Check $frontendOut."
    }
}

Write-Host '[6/6] GeoPulse Local Stack Ready!' -ForegroundColor Green
Write-Host ''
Write-Host "  Frontend App      : http://localhost:5173"
Write-Host "  Backend Health    : http://localhost:$apiPort/actuator/health"
Write-Host "  Swagger UI        : http://localhost:$apiPort/swagger-ui.html"
Write-Host "  OpenAPI JSON      : http://localhost:$apiPort/v3/api-docs"
Write-Host "  Postgres / Redis  : localhost:$pgPort ($pgDb) / localhost:$redisPort"
Write-Host "  Kafka KRaft       : localhost:$kafkaPort"
Write-Host "  Logs & PIDs       : $LocalDir"
Write-Host ''
Write-Host '  Demo emails (password stored safely in .env.local under GEOPULSE_DEMO_PASSWORD):' -ForegroundColor Cyan
Write-Host '    Admin    : admin@geopulse.local (or BOOTSTRAP_ADMIN_PASSWORD in .env.local)'
Write-Host '    Customer : customer.demo@geopulse.local'
Write-Host '    Provider : provider.online1@geopulse.local (VERIFIED, ONLINE - Plumbing/Electrical)'
Write-Host '    Provider : provider.online2@geopulse.local (VERIFIED, ONLINE - HVAC/Appliances)'
Write-Host '    Provider : provider.online3@geopulse.local (VERIFIED, ONLINE - Roadside/Locksmith)'
Write-Host '    Provider : provider.offline@geopulse.local (VERIFIED, OFFLINE)'
Write-Host '    Provider : provider.pending@geopulse.local (PENDING - ready for Admin verification demo)'
Write-Host ''
Write-Host '  To stop safely without deleting database data: .\scripts\stop-local.ps1' -ForegroundColor Yellow
