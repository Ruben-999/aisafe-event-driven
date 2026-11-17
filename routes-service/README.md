# Componente Routes — AISafe distribuído

Rotas entre aeroportos, histórico de alterações e rede de rotas (US110–US114, US209, US214–US216), mais os contratos
usados pelo Aircraft (US203) e pelo Airports (US210). Rotas **particionadas por réplica** (chave = id da rota, UUID),
com **GET reencaminhado entre réplicas** e **alterações executadas na réplica dona**. Aeroportos validados no
componente Airports; popularidade das rotas pedida ao Flight Ops.

- Decisões de desenho: [`docs/Decisoes.md`](docs/Decisoes.md)
- Modelo de domínio: [`docs/Routes-DM.puml`](docs/Routes-DM.puml)
- Sequências: [`docs/SD-criar-rota.puml`](docs/SD-criar-rota.puml),
  [`docs/SD-get-reencaminhado.puml`](docs/SD-get-reencaminhado.puml),
  [`docs/SD-alternativas.puml`](docs/SD-alternativas.puml)
- Contratos com os outros componentes: [`../docs/Contratos-API.md`](../docs/Contratos-API.md) §3

## Arquitetura interna (DDD)
```
pt.isep.sidis.aisafe.routes
├── domain/        FlightRoute (aggregate root), RouteId (VO, UUID), IataCode (VO, referência ao Airports),
│                  RouteRequirements, RouteStatus, RouteHistory (VOs), GreatCircleDistance, FlightRouteRepository
├── application/   RouteCommandService (US110, US112), RouteQueryService (US111, US113, US114 + reencaminhamento),
│   │              RouteView/HistoryView (trocados entre réplicas), AirportInfo, RouteFlightCount
│   └── network/   RouteNetworkService (US209, US214–US216, contratos), estratégias de ordenação e procura (Strategy)
├── api/           RouteController, InternalPeerController (/internal), GlobalExceptionHandler, ReplicaHeaders, DTOs
├── infrastructure/ peers (PeerClient, PeerFanOut), remote (Airports, Flight Ops: round robin + failover +
│                  circuit breaker), security (JWT, mTLS), tls, audit, resilience  ← iguais ao Aircraft/Airports
└── bootstrap/     RouteBootstrapper (rotas iniciais diferentes por réplica)
```

## API
| Método | Path | Papéis | US |
|--------|------|--------|----|
| POST | `/api/routes` | ATCC | US110 — `{originIata, destinationIata, estimatedFlightTimeMinutes, minimumRangeKm, minimumCapacity}` |
| GET | `/api/routes/{id}` | ATCC, BO, SERVICE | US113 (reencaminhado se preciso; usado pelo Flight Ops) |
| GET | `/api/routes/{id}/history` | ATCC, BO, SERVICE | US111 |
| PATCH | `/api/routes/{id}` | ATCC, BO | US112 — detalhes e/ou `{"status":"INACTIVE"}` (na réplica dona) |
| GET | `/api/routes/search?origin=&destination=` | ATCC, BO, SERVICE | US114 (todos os shards) |
| GET | `/api/routes/by-airport/{iata}` | ATCC, BO, SERVICE | US209 |
| GET | `/api/routes/active?sortBy=popularity\|distance` | ATCC, BO, SERVICE | US214 (popularidade via Flight Ops) |
| GET | `/api/routes/network/total-distance` | ATCC, BO, SERVICE | US215 |
| GET | `/api/routes/alternatives?origin=&destination=` | ATCC, BO, SERVICE | US216 |
| GET | `/api/routes/compatible?range=&capacity=` | ATCC, BO, SERVICE | contrato Aircraft (US203) |
| GET | `/api/routes/stats/by-airport` | BO, SERVICE | contrato Airports (US210) |
| GET | `/api/replica` | ADMIN, BO, ATCC, SERVICE | estado da réplica e dos circuit breakers |
| — | `/internal/routes/**` | SERVICE | só entre réplicas (dados locais, nunca reencaminha) |

Erros em RFC 9457: 400 validação · 401 · 403 · 404 (rota/aeroporto; `partial` se um par não respondeu) ·
409 (par origem-destino duplicado, estado já é o pedido, concorrência) · 422 (aeroporto inexistente ou não
operacional) · 503 (BD desta réplica, Airports na criação ou Flight Ops na popularidade).
Cabeçalhos: `X-Served-By`, `X-Partial-Result`, `X-Unavailable-Replicas`, `X-Uniqueness-Check`, `X-Request-Id`.

## Como correr (2 réplicas)
```powershell
cd Projects/Assignment1
cd infra; docker compose up -d pg-routes-r1 pg-routes-r2; cd ..
.\scripts\run-routes.ps1 -Replica 1 -Tls      # https://localhost:8041 (sem -Tls: http + chave de serviço)
.\scripts\run-routes.ps1 -Replica 2 -Tls      # https://localhost:8042
```
Git Bash: `TLS=1 ./scripts/run-routes.sh 1`. O `scripts/deploy.ps1 [-Tls]` arranca tudo. Para criar rotas é preciso
o Airports a correr (8031/8032); para `sortBy=popularity`, o Flight Ops (8061/8062).

| Réplica | App | BD | Rotas iniciais (`SEED_SET`) |
|---------|-----|----|-----------------------------|
| r1 | 8041 | 5441 | LIS→OPO, OPO→LIS, LIS→FAO, LIS→MAD |
| r2 | 8042 | 5442 | MAD→LHR, LHR→JFK, MAD→JFK |

## Testes
`./mvnw test` → **41 testes** (H2, sem Docker): domínio (`FlightRouteTest`), BFS (`MinStopsRouteSearchTest`), retry no reencaminhamento (`PeerFanOutTest`),
serviço de comandos com Airports/par simulados (`RouteCommandServiceTest`), API completa com Airports e Flight Ops
simulados (`RouteApiIntegrationTest`) e **duas réplicas reais** com um Airports simulado (`TwoReplicasDistributedTest`).

## Demonstração (verificada a 2026-10-14, sistema completo com HTTPS + mTLS)
Auth r1, Aircraft r1/r2, Airports r1/r2, Routes r1/r2:
1. Pesquisa na r1 → 7 rotas dos dois shards (`storedOn` r1 e r2).
2. Criar OPO→MAD na r1 → 201, distância 438,1 km calculada com as coordenadas do Airports (OPO está na airports-r1 e
   MAD na airports-r2). Repetir → 409; MAD→JFK (existe na r2) → 409 "stored on replica routes-r2".
3. GET dessa rota na r2 → `X-Served-By: routes-r1`; PATCH na r2 → aplicado na r1; histórico com as 3 entradas.
4. Aeroporto inexistente → 422.
5. US216 LIS→JFK → `LIS→MAD (routes-r1) + MAD→JFK (routes-r2)`, 1 escala, 6274,2 km.
6. US214 por distância → 200; por popularidade → 200 com `usageCount` vindo do Flight Ops (verificado a 2026-10-14 com
   o sistema completo); com o Flight Ops todo em baixo → 503 claro, e por distância continua a funcionar.
7. **Contratos do Tomás**: US203 no Aircraft e US210 no Airports passaram de 503 a 200. Auditoria do Routes mostra
   `aisafe-aircraft-r1[SERVICE]`, `aisafe-airports-r1[SERVICE]` e `aisafe-routes-r2[SERVICE]`.
8. routes-r2 desligada → pesquisa com `X-Partial-Result: true`; GET de uma rota da r2 → 404 com aviso de que pode
   estar na réplica em baixo.
9. Airports todo desligado → criar rota 503; rotas de/para LIS (US209) continuam a responder.
