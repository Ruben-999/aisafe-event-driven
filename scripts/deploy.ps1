<#
.SYNOPSIS
  Arranca o sistema completo: infraestrutura (Docker) + 2 instâncias de cada serviço, cada uma na sua janela.
.EXAMPLE
  .\scripts\deploy.ps1                       # infra + 14 instâncias (Flight Ops: 2 de escrita + 2 de leitura)
  .\scripts\deploy.ps1 -Services aircraft,maintenance
  .\scripts\deploy.ps1 -WithObservability    # também Jaeger, Prometheus e Grafana
  .\scripts\deploy.ps1 -Stop                 # pára as instâncias (janelas) e a infraestrutura
#>
param(
    [string[]]$Services = @('auth', 'aircraft', 'airports', 'routes', 'maintenance', 'flightops'),
    [switch]$WithObservability,
    [switch]$Stop
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$infra = Join-Path $root 'infra'

if ($Stop) {
    Get-CimInstance Win32_Process -Filter "Name = 'java.exe'" |
        Where-Object { $_.CommandLine -match '(auth|aircraft|airports|routes|maintenance|flight-operations)-service-.*\.jar' } |
        ForEach-Object { Stop-Process -Id $_.ProcessId -Force }
    Push-Location $infra
    try { docker compose --profile core --profile obs stop } finally { Pop-Location }
    return
}

$profiles = @('--profile', 'infra') + ($Services | ForEach-Object { '--profile', $_ })
if ($WithObservability) { $profiles += @('--profile', 'obs') }
Push-Location $infra
try { docker compose @profiles up -d --wait } finally { Pop-Location }

# Compila tudo uma vez; as instâncias arrancam depois com -NoBuild.
Push-Location $root
try { & .\mvnw.cmd -q package -DskipTests } finally { Pop-Location }

$run = Join-Path $PSScriptRoot 'run.ps1'
foreach ($s in $Services) {
    $roles = if ($s -eq 'flightops') { @('command', 'query') } else { @('all') }
    foreach ($role in $roles) {
        foreach ($r in 1, 2) {
            Start-Process powershell -ArgumentList '-NoExit', '-File', $run, '-Service', $s, '-Replica', $r, '-Role', $role, '-NoBuild'
        }
    }
}
# Replay (Desenho §5.5): as instâncias que começaram a ouvir depois de outras publicarem recebem os eventos que
# perderam. Espera que o Auth e as instâncias de escrita estejam de pé e pede a cada uma que republique a sua outbox.
$ports = @()
foreach ($s in $Services) {
    $n = @{ auth = 1; aircraft = 2; airports = 3; routes = 4; maintenance = 5; flightops = 6 }[$s]
    $ports += (8000 + 10 * $n + 1), (8000 + 10 * $n + 2)
}
foreach ($p in $ports + 8011) {
    for ($i = 0; $i -lt 60; $i++) {
        try { if ((Invoke-WebRequest "http://localhost:$p/actuator/health" -UseBasicParsing -TimeoutSec 2).StatusCode -eq 200) { break } } catch {}
        Start-Sleep -Seconds 3
    }
}
$token = (Invoke-RestMethod -Method Post 'http://localhost:8011/api/v1/auth/login' -ContentType 'application/json' `
    -Body '{"username":"admin","password":"admin123"}').token
foreach ($p in $ports | Where-Object { $_ -notin 8011, 8012 }) {
    try {
        $r = Invoke-RestMethod -Method Post "http://localhost:$p/api/v1/admin/events/replay" -Headers @{ Authorization = "Bearer $token" }
        Write-Host "replay :$p -> $($r.republished) eventos"
    } catch { Write-Host "replay :$p falhou: $($_.Exception.Message)" -ForegroundColor Yellow }
}
Write-Host 'Instâncias a arrancar (uma janela cada). UI do RabbitMQ: http://localhost:15672 (aisafe / aisafe-dev)' -ForegroundColor Cyan
