#!/usr/bin/env bash
# Arranca uma instância de um serviço do AISafe A2 (equivalente a run.ps1).
#   ./scripts/run.sh aircraft 1               # aircraft-r1, porta 8021, modo all
#   ./scripts/run.sh flightops 1 command      # flightops-cmd-r1, porta 8061
#   ./scripts/run.sh flightops 2 query        # flightops-qry-r2, porta 8064
#   NO_BUILD=1 ./scripts/run.sh routes 2      # sem recompilar
set -euo pipefail

service="${1:?serviço: auth|aircraft|airports|routes|maintenance|flightops}"
replica="${2:?instância: 1|2}"
role="${3:-all}"
root="$(cd "$(dirname "$0")/.." && pwd)"

case "$service" in
  auth) n=1; module=auth-service ;;
  aircraft) n=2; module=aircraft-service ;;
  airports) n=3; module=airports-service ;;
  routes) n=4; module=routes-service ;;
  maintenance) n=5; module=maintenance-service ;;
  flightops) n=6; module=flight-operations-service ;;
  *) echo "serviço desconhecido: $service" >&2; exit 1 ;;
esac
if [[ "$service" == flightops && "$role" == all ]]; then
  echo "Flight Ops corre separado: usa 'command' ou 'query'." >&2; exit 1
fi

env_file="$root/infra/.env"; [[ -f "$env_file" ]] || env_file="$root/infra/.env.example"
set -a; source <(grep -E '^[A-Z_]+=' "$env_file"); set +a

if [[ "$service" == flightops ]]; then
  if [[ "$role" == command ]]; then instance="flightops-cmd-r$replica"; port=$((8060 + replica))
  else instance="flightops-qry-r$replica"; port=$((8062 + replica)); fi
else
  instance="$service-r$replica"; port=$((8000 + 10 * n + replica))
fi

if [[ "$role" != all ]]; then export SPRING_PROFILES_ACTIVE="$role"; else unset SPRING_PROFILES_ACTIVE; fi
export SERVER_PORT="$port" INSTANCE_ID="$instance" AISAFE_INSTANCE_INDEX="$replica" AISAFE_ROLE="$role" SEED_SET="$replica"
export DB_URL="jdbc:postgresql://localhost:54$n$replica/$service" DB_USER="$service" DB_PASSWORD="$PG_PASSWORD"
export MONGO_URI="mongodb://localhost:270$n$replica/$service" REDIS_URL="redis://localhost:63$n$replica"
export RABBIT_ADDRESSES="localhost:5672,localhost:5673,localhost:5674"

jar="$root/$module/target/$module-0.1.0-SNAPSHOT.jar"
if [[ -z "${NO_BUILD:-}" || ! -f "$jar" ]]; then
  (cd "$root" && ./mvnw -q -pl "$module" -am package -DskipTests)
fi
echo "$instance ($role) -> http://localhost:$port"
exec "${JAVA_HOME:+$JAVA_HOME/bin/}java" -jar "$jar"
