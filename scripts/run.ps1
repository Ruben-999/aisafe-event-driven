<#
.SYNOPSIS
  Arranca uma instância de um serviço do AISafe A2.
.EXAMPLE
  .\scripts\run.ps1 -Service aircraft -Replica 1                 # aircraft-r1, porta 8021, modo all
  .\scripts\run.ps1 -Service flightops -Replica 1 -Role command   # flightops-cmd-r1, porta 8061
  .\scripts\run.ps1 -Service flightops -Replica 2 -Role query     # flightops-qry-r2, porta 8064
  .\scripts\run.ps1 -Service routes -Replica 2 -NoBuild           # sem recompilar
.NOTES
  Pré-requisitos: JDK 21+ e a infraestrutura a correr
  (cd infra; docker compose --profile infra --profile <serviço> up -d).
  Cada instância num terminal diferente. Ctrl+C para parar.
  Esquema de portas: app 80Nx, PostgreSQL 54Nx, MongoDB 270Nx, Redis 63Nx (ver infra/docker-compose.yml).
#>
param(
    [Parameter(Mandatory = $true)][ValidateSet('auth', 'aircraft', 'airports', 'routes', 'maintenance', 'flightops')]
    [string]$Service,
    [Parameter(Mandatory = $true)][ValidateRange(1, 2)][int]$Replica,
    [ValidateSet('all', 'command', 'query')][string]$Role,
    [switch]$NoBuild
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot

$services = @{
    auth        = @{ N = 1; Module = 'auth-service' }
    aircraft    = @{ N = 2; Module = 'aircraft-service' }
    airports    = @{ N = 3; Module = 'airports-service' }
    routes      = @{ N = 4; Module = 'routes-service' }
    maintenance = @{ N = 5; Module = 'maintenance-service' }
    flightops   = @{ N = 6; Module = 'flight-operations-service' }
}
$svc = $services[$Service]
$n = $svc.N

# Flight Ops corre com escrita e leitura separadas (Desenho §5.2); os outros em modo "all".
if (-not $Role) { $Role = 'all' }
if ($Service -eq 'flightops' -and $Role -eq 'all') { throw 'Flight Ops corre separado: usa -Role command ou -Role query.' }

# Variáveis partilhadas (infra/.env ou, se não existir, infra/.env.example)
$envFile = Join-Path $root 'infra/.env'
if (-not (Test-Path $envFile)) { $envFile = Join-Path $root 'infra/.env.example' }
Get-Content $envFile | Where-Object { $_ -match '^\s*[A-Z_]+=' } | ForEach-Object {
    $name, $value = $_ -split '=', 2
    Set-Item -Path "Env:$($name.Trim())" -Value $value.Trim()
}

# JDK 21 ou superior (o java no PATH pode ser outro; inclui a pasta .jdks do IntelliJ)
if (-not $env:JAVA_HOME -or -not (Test-Path (Join-Path $env:JAVA_HOME 'bin/java.exe'))) {
    $jdk = Get-ChildItem 'C:\Program Files\Eclipse Adoptium', 'C:\Program Files\Java', (Join-Path $env:USERPROFILE '.jdks'), $env:USERPROFILE -Directory -ErrorAction SilentlyContinue |
        Where-Object { $_.Name -match '(open)?jdk-?(2[1-9])' -and (Test-Path (Join-Path $_.FullName 'bin/java.exe')) } |
        Select-Object -First 1
    if ($jdk) { $env:JAVA_HOME = $jdk.FullName } else { throw 'JDK 21+ não encontrado: define JAVA_HOME.' }
}

# Identidade e portas da instância
if ($Service -eq 'flightops') {
    $kind = if ($Role -eq 'command') { 'cmd' } else { 'qry' }
    $instanceId = "flightops-$kind-r$Replica"
    $port = if ($Role -eq 'command') { 8060 + $Replica } else { 8062 + $Replica }
} else {
    $instanceId = "$Service-r$Replica"
    $port = 8000 + 10 * $n + $Replica
}

$env:SERVER_PORT           = "$port"
$env:INSTANCE_ID           = $instanceId
$env:AISAFE_INSTANCE_INDEX = "$Replica"
$env:AISAFE_ROLE           = $Role
# Perfil Spring do papel: application-command/-query.properties excluem a BD que esse lado não usa.
$env:SPRING_PROFILES_ACTIVE = if ($Role -eq 'all') { '' } else { $Role }
$env:SEED_SET              = "$Replica"
$env:DB_URL                = "jdbc:postgresql://localhost:54$n$Replica/$Service"
$env:DB_USER               = $Service
$env:DB_PASSWORD           = $env:PG_PASSWORD
$env:MONGO_URI             = "mongodb://localhost:270$n$Replica/$Service"
$env:REDIS_URL             = "redis://localhost:63$n$Replica"
$env:RABBIT_ADDRESSES      = 'localhost:5672,localhost:5673,localhost:5674'

$jar = Join-Path $root "$($svc.Module)/target/$($svc.Module)-0.1.0-SNAPSHOT.jar"
if (-not $NoBuild -or -not (Test-Path $jar)) {
    Push-Location $root
    try { & .\mvnw.cmd -q -pl $svc.Module -am package -DskipTests } finally { Pop-Location }
}

Write-Host "$instanceId ($Role) -> http://localhost:$port" -ForegroundColor Cyan
& (Join-Path $env:JAVA_HOME 'bin/java.exe') -jar $jar
