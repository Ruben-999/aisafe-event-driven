# Componente Airports — AISafe distribuído

Componente 3 de 6 (ver [`../docs/DDD.md`](../docs/DDD.md)). Responsável por **aeroportos**: pistas,
certificações de modelos, instalações, fotos, horário e contactos (WP2 do PSOFT: US106–US109, US106a,
US207–US211). Responsável: Tomás.

- Decisões de desenho: [`docs/Decisoes.md`](docs/Decisoes.md) (as transversais estão no Aircraft)
- Modelo de domínio: [`docs/Airports-DM.puml`](docs/Airports-DM.puml)
- Diagramas de sequência: [`SD-certificar-modelo`](docs/SD-certificar-modelo.puml),
  [`SD-aeroportos-mais-movimentados`](docs/SD-aeroportos-mais-movimentados.puml); o GET reencaminhado é igual ao do
  Aircraft ([`SD-get-reencaminhado`](../aircraft-service/docs/SD-get-reencaminhado.puml))
- Contratos com os outros componentes: [`../docs/Contratos-API.md`](../docs/Contratos-API.md)

## Em resumo — como está distribuído
- **Aeroportos particionados** pelo código IATA: cada um vive na réplica que o registou.
- GET sem o aeroporto local → pares em paralelo → `X-Served-By`. Pesquisas/agrupamentos → todos os shards.
- **Todas as alterações** (estado, certificação, instalação, foto, horário/contactos) são um `AirportCommand`
  executado na **réplica dona**; se o pedido chegar a outra réplica, o comando é reencaminhado.
- **Certificação validada no Aircraft** (o modelo tem de existir e ser do fabricante indicado).
- **US210** junta os aeroportos de todos os shards com as contagens de rotas do **Routes**.
- Par em baixo → resposta parcial (`X-Partial-Result`); componente dependente em baixo → 503 explícito.

## Arquitetura interna (DDD)
```
pt.isep.sidis.aisafe.airports
├── domain/          Airport (aggregate root), IataCode, AirportDetails, AirportState, Runway, ModelCertification,
│                    Facility, Photo, OperatingHours, AirportContact, repositório, exceções
├── application/     AirportCommandService, AirportQueryService, AirportStatsService, AirportCommand, AirportView
├── api/             AirportController, InternalPeerController, ReplicaInfoController, DTOs, GlobalExceptionHandler
├── infrastructure/  peers (PeerClient, PeerFanOut), remote (Aircraft, Routes), resilience, security, tls, audit
└── bootstrap/       AirportBootstrapper (aeroportos diferentes por shard)
```

## API
| Método | Path | Papéis | US |
|--------|------|--------|----|
| POST | `/api/airports` | BACKOFFICE | US106, US207 (instalações/fotos opcionais) |
| GET | `/api/airports?name=&city=&country=` | todos + SERVICE | US108 (todos os shards) |
| GET | `/api/airports/{iata}` | todos + SERVICE | US107 (reencaminhado se preciso) |
| POST | `/api/airports/{iata}/certifications` | BACKOFFICE, ATCC | US106a (validado no Aircraft) |
| PATCH | `/api/airports/{iata}/status` | BACKOFFICE | US109 (`{"state": "CLOSED"}`) |
| POST | `/api/airports/{iata}/facilities` | BACKOFFICE | US207 |
| POST | `/api/airports/{iata}/photos` | BACKOFFICE | US207 |
| PATCH | `/api/airports/{iata}/details` | BACKOFFICE | US208 (horário e/ou contactos) |
| GET | `/api/airports/statistics/busiest?limit=` | BACKOFFICE | US210 (usa Routes) |
| GET | `/api/airports/grouped?by=region\|country` | BACKOFFICE, ATCC | US211 |
| GET | `/api/replica` | ADMIN, BACKOFFICE, ATCC | estado da réplica e dos circuit breakers |
| — | `/internal/airports/**` | SERVICE | só entre réplicas |

"todos" = BACKOFFICE, ATCC, MAINTENANCE_TECHNICIAN, MAINTENANCE_SUPERVISOR, ADMIN. Os componentes Routes e
Flight Ops leem `GET /api/airports/{iata}` com o papel SERVICE (mTLS). Erros em RFC 9457: 400 · 401 · 403 · 404 ·
409 (duplicado, já certificado, transição inválida, concorrência) · 422 (modelo inexistente no Aircraft) · 503.

## Como correr (2 réplicas)
```powershell
cd infra; docker compose up -d pg-airports-r1 pg-airports-r2; cd ..
.\scripts\run-airports.ps1 -Replica 1          # http://localhost:8031
.\scripts\run-airports.ps1 -Replica 2          # http://localhost:8032
```
Git Bash: `./scripts/run-airports.sh 1|2`. Com HTTPS + mTLS: `-Tls` / `TLS=1` (ver [`../infra/mtls`](../infra/mtls/README.md)).
A certificação precisa do Aircraft a correr (8021/8022) e a US210 do Routes (8041/8042).

| Réplica | App | BD | Aeroportos iniciais no shard |
|---------|-----|----|------------------------------|
| r1 | 8031 | 5431 | OPO, LIS, FAO |
| r2 | 8032 | 5432 | MAD, LHR, JFK |

Variáveis: as mesmas do Aircraft (`SERVER_PORT`, `REPLICA_ID`, `DB_*`, `PEERS`, `SEED_SET`, `JWT_SECRET`,
`SERVICE_API_KEY`, `TLS_*`), com `AIRCRAFT_REPLICAS` e `ROUTES_REPLICAS` para os componentes de que depende.

## Verificado com PostgreSQL e mTLS (2026-10-07)
- `GET /api/airports/MAD` na r1 → 200, `X-Served-By: airports-r2`.
- Certificar E195-E2 em JFK através da r1: o modelo é validado no Aircraft (a auditoria do Aircraft regista
  `principal=aisafe-airports-r1[SERVICE]`, identificado pelo certificado) e a certificação é aplicada na r2 (dona) —
  o mesmo `requestId` nas três réplicas. Modelo inexistente → 422.
- `GET /api/airports/grouped?by=country` na r2 junta os dois shards; US210 sem Routes → 503.

## Testes
```bash
./mvnw test     # 47 testes (inclui PeerFanOutTest), H2 em memória
```
`AirportDomainTest` (invariantes do agregado), `AirportServicesTest` (reencaminhamento, comandos na dona,
validação no Aircraft, US210/US211), `AirportApiIntegrationTest` (RBAC, validação, 404/409/422/503, HATEOAS),
`CircuitBreakerTest` e `TwoReplicasDistributedTest` (duas réplicas reais a falar por HTTP).
