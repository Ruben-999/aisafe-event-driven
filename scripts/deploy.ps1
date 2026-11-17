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
Write-Host 'Instâncias a arrancar (uma janela cada). UI do RabbitMQ: http://localhost:15672 (aisafe / aisafe-dev)' -ForegroundColor Cyan
