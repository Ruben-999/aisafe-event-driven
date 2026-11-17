# Componente Aircraft — AISafe distribuído

Componente 2 de 6 (ver [`../docs/DDD.md`](../docs/DDD.md)). Responsável por **modelos de aeronave** e
**aeronaves** (WP1 do PSOFT: US101–US105, US201–US206). Responsável: Tomás.

- Decisões de desenho: [`docs/Decisoes.md`](docs/Decisoes.md)
- Modelo de domínio: [`docs/Aircraft-DM.puml`](docs/Aircraft-DM.puml)
- Diagramas de sequência: [`SD-get-reencaminhado`](docs/SD-get-reencaminhado.puml),
  [`SD-registar-aeronave`](docs/SD-registar-aeronave.puml), [`SD-alterar-estado`](docs/SD-alterar-estado.puml),
  [`SD-replicacao-modelos`](docs/SD-replicacao-modelos.puml)
- Contratos com os outros componentes: [`../docs/Contratos-API.md`](../docs/Contratos-API.md)

## Em resumo — como está distribuído
| Dados | Estratégia | Porquê |
|-------|-----------|--------|
| **Aeronaves** | **Particionadas** (sharding): cada uma vive na réplica que a registou | escala a escrita e o armazenamento; é a estratégia 2 do enunciado |
| **Modelos** | **Replicados** em todas as réplicas (last-writer-wins + anti-entropia) | poucos, lidos em cada registo de aeronave |

- GET de uma aeronave que não está no shard local → pergunta **em paralelo** aos pares → `X-Served-By` diz quem a tinha.
- Pesquisas → local ∪ pares, ordenado, **paginado depois de agregar**.
- Par em baixo → resposta na mesma, com `X-Partial-Result: true` e `X-Unavailable-Replicas` (AP).
- Alteração de estado numa réplica que não é a dona → **reencaminhada para a dona**.
- Circuit breaker por par, timeouts curtos, retry com backoff, BD que falha → 503 em 2 s.

## Arquitetura interna (DDD)
```
pt.isep.sidis.aisafe.aircraft
├── domain/          AircraftModel, Aircraft (aggregate roots), value objects, repositórios, exceções
├── application/     AircraftModelService, ModelReplicationService, AircraftCommandService,
│                    AircraftQueryService, FleetReportService, Aggregated (resultado + réplicas em falta)
├── api/             AircraftModelController, AircraftController, InternalPeerController, ReplicaInfoController,
│                    DTOs, GlobalExceptionHandler (RFC 9457)
├── infrastructure/
│   ├── peers/       PeerClient (API interna dos pares), PeerFanOut (paralelo + prazo + circuit breaker)
│   ├── remote/      ReplicatedComponentClient (round robin + failover), OtherComponentsClient (Routes, Flight Ops)
│   ├── resilience/  CircuitBreaker
│   ├── security/    JwtTokenValidator, JwtAuthenticationFilter, ServiceAuthenticationFilter (mTLS / chave), SecurityConfig
│   ├── tls/         HttpClients (TLS 1.3 / mTLS nos clientes, X-Request-Id)
│   └── audit/       RequestIdFilter, AuditFilter (logs/audit-<réplica>.log)
└── bootstrap/       AircraftBootstrapper (modelos iguais em todas; aeronaves diferentes por shard)
```

## API
| Método | Path | Papéis | US |
|--------|------|--------|----|
| POST | `/api/aircraft-models` | BACKOFFICE | US101, US202 (imagem opcional) |
| GET | `/api/aircraft-models` | todos + SERVICE | lista (local ∪ pares) |
| GET | `/api/aircraft-models/{modelName}` | todos + SERVICE | — (ETag = versão) |
| PATCH | `/api/aircraft-models/{modelName}/specifications` | BACKOFFICE | US201 (`If-Match: "<versão>"`) |
| GET | `/api/aircraft-models/top-utilized?metric=assignments\|flight_hours` | BACKOFFICE, ATCC | US204 (usa Flight Ops) |
| POST | `/api/aircrafts` | BACKOFFICE, ATCC | US102 |
| GET | `/api/aircrafts?model=&status=&year=&page=&size=` | todos + SERVICE | US104 (todos os shards, paginado) |
| GET | `/api/aircrafts/{reg}` | todos + SERVICE | US103 (reencaminhado se preciso) |
| GET | `/api/aircrafts/{reg}/status` | todos + SERVICE | US205 |
| PATCH | `/api/aircrafts/{reg}/status` | BACKOFFICE, ATCC, SERVICE | US105 (`{status, version}`) |
| GET | `/api/aircrafts/{reg}/compatible-routes` | ATCC, BACKOFFICE | US203 (usa Routes) |
| GET | `/api/aircrafts/operational-hours` | ATCC, BACKOFFICE | US206 (usa Flight Ops) |
| GET | `/api/replica` | ADMIN, BACKOFFICE, ATCC | estado da réplica e dos circuit breakers |
| — | `/internal/**` | SERVICE | só entre réplicas (dados locais, replicação de modelos) |
| GET | `/actuator/health`, `/swagger-ui.html` | público | |

"todos" = BACKOFFICE, ATCC, MAINTENANCE_TECHNICIAN, MAINTENANCE_SUPERVISOR, ADMIN. Erros em RFC 9457
(ProblemDetail): 400 validação · 401 sem token/token inválido · 403 papel · 404 · 409 duplicado/versão ·
503 BD desta réplica ou componente dependente indisponível.

## Como correr (2 réplicas)
Pré-requisitos: JDK 21+ (`JAVA_HOME`), Docker Desktop a correr, `infra/.env` (copiado de `.env.example`).
```powershell
cd infra; docker compose up -d pg-auth-r1 pg-aircraft-r1 pg-aircraft-r2; cd ..
.\scripts\run-auth.ps1 -Replica 1 -Replicas 1      # para obter tokens (terminal 1)
.\scripts\run-aircraft.ps1 -Replica 1              # http://localhost:8021 (terminal 2)
.\scripts\run-aircraft.ps1 -Replica 2              # http://localhost:8022 (terminal 3)
```
Git Bash: `./scripts/run-aircraft.sh 1` e `./scripts/run-aircraft.sh 2`. Com HTTPS + mTLS: `-Tls` (ver
[`../infra/mtls/README.md`](../infra/mtls/README.md)).

| Réplica | App | BD (host) | Aeronaves iniciais no shard |
|---------|-----|-----------|-----------------------------|
| r1 | 8021 | 5421 | CS-TVA, CS-TVB (737-800), CS-TNA (A320, em manutenção) |
| r2 | 8022 | 5422 | CS-TOA (A330-900), CS-TNB (A320, em voo), PR-AXA (E195-E2, inativa) |

Modelos iniciais (em todas): 737-800, A320, A330-900, E195-E2.

## Variáveis de ambiente
| Variável | Omissão | Significado |
|----------|---------|-------------|
| `SERVER_PORT` | 8021 | porta |
| `REPLICA_ID` | aircraft-r1 | identificador da réplica (dono dos registos, desempate LWW) |
| `DB_URL` / `DB_USER` / `DB_PASSWORD` | r1 local | PostgreSQL desta réplica |
| `PEERS` | vazio | URLs dos pares, separadas por vírgula |
| `SEED_SET` | vazio | aeronaves iniciais deste shard (1, 2) |
| `ROUTES_REPLICAS`, `FLIGHTOPS_REPLICAS` | 8041/8042, 8061/8062 | réplicas dos componentes de que depende |
| `JWT_SECRET` | dev | segredo HS256 (igual em todos os componentes) |
| `SERVICE_API_KEY` | dev | chave de serviço (modo sem TLS) |
| `TLS_ENABLED`, `TLS_KEYSTORE`, `TLS_TRUSTSTORE`, `..._PASSWORD`, `REQUIRE_CLIENT_CERT` | desligado | HTTPS + mTLS |
| `SYNC_INTERVAL` | 60s | anti-entropia dos modelos |

## Demonstração rápida (Git Bash)
```bash
TOKEN=$(curl -s -X POST localhost:8011/api/auth/login -H 'Content-Type: application/json' \
  -d '{"username":"atcc","password":"atcc123"}' | sed 's/.*"token":"\([^"]*\)".*/\1/')

# CS-TOA está no shard da r2; o pedido vai à r1 → X-Served-By: aircraft-r2
curl -i localhost:8021/api/aircrafts/CS-TOA -H "Authorization: Bearer $TOKEN"

# pesquisa na r2 junta os dois shards (6 aeronaves)
curl -s localhost:8022/api/aircrafts -H "Authorization: Bearer $TOKEN"

# parar a r2 (Ctrl+C) e repetir na r1 → X-Partial-Result: true, X-Unavailable-Replicas: http://localhost:8022
curl -i localhost:8021/api/aircrafts -H "Authorization: Bearer $TOKEN"

# simular falha da BD da r2 → a r2 responde 503 e o health fica DOWN; a r1 continua (resposta parcial)
docker stop pg-aircraft-r2
```
Medido localmente (2026-10-07): GET local ≈ 18 ms · GET reencaminhado ≈ 33 ms · pesquisa agregada ≈ 70 ms.
A auditoria de cada réplica fica em `aircraft-service/logs/audit-aircraft-rX.log`; o mesmo `requestId` aparece
em todas as réplicas por onde o pedido passou.

## Testes
```bash
./mvnw test     # 71 testes (inclui PeerFanOutTest), H2 em memória (não precisa de Docker)
```
- `AircraftDomainTest` — value objects, revisão replicada, last-writer-wins, optimistic locking.
- `CircuitBreakerTest` — fechado → aberto → meio-aberto → fechado/aberto.
- `AircraftQueryAndCommandServiceTest` — reencaminhamento, agregação, respostas parciais, circuito aberto,
  unicidade entre shards, escrita reencaminhada para a dona, recusa da dona devolvida ao cliente.
- `FleetReportServiceTest` — US203/US204/US206 por composição via API.
- `AircraftApiIntegrationTest` — RBAC (401/403), validação (400), 404/409, HATEOAS, ETag/If-Match, paginação,
  API interna só com identidade de serviço, 503 quando um componente dependente está em baixo.
- `TwoReplicasDistributedTest` — **duas réplicas reais** (dois contextos Spring, portas e BDs diferentes):
  GET reencaminhado, pesquisa agregada, propagação de modelos, duplicado detetado noutro shard, escrita
  reencaminhada para a dona, e respostas parciais depois de desligar uma réplica.
