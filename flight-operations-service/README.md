# Flight Ops — AISafe A2 (CQRS com escrita e leitura em processos separados)

O Flight Ops corre **sempre separado** (Desenho §5.2): o mesmo JAR arranca como

| Processo | Papel | BD | Serve |
|---|---|---|---|
| `flightops-cmd-r1/r2` (8061/8062) | `command` | PostgreSQL | `POST /api/v1/scheduled-flights`, `PATCH .../{id}/status` |
| `flightops-qry-r1/r2` (8063/8064) | `query` | MongoDB + Redis | `GET` voos, voos por aeronave, estatísticas, `GET /api/v1/commands/{id}` |

- **Escrita:** US212 é validado só com **cópias locais** dos dados de Aircraft, Routes e Airports (`fo_aircraft_ref`,
  `fo_model_ref`, `fo_route_ref`, `fo_airport_ref`), alimentadas pelos eventos deles — no A1 eram 4 GETs síncronos.
  Dona = hash da matrícula: todos os voos de uma aeronave estão na mesma instância e a sobreposição é local.
  Cada voo publica `flightops.flight.scheduled|status-changed` pela outbox.
- **Leitura:** projeção `flight_view` em MongoDB com os voos de todas as instâncias de escrita.

```powershell
.\scripts\run.ps1 -Service flightops -Replica 1 -Role command   # 8061
.\scripts\run.ps1 -Service flightops -Replica 1 -Role query     # 8063
```

**Verificado no sistema real (2026-11-17):** voo pedido à cmd-r2 → executado pela cmd-r1 (`X-Command-Owner`) → lido nas
qry-r1/r2 (`X-Served-By`); cmd-r1 parada → 202 + PENDING, leituras continuam; cmd-r1 volta → DONE. As rotas e os
aeroportos foram publicados a partir do contrato (`contracts/examples`), porque o Routes e o Airports ainda não publicam.

Testes: `FlightOpsCqrsIntegrationTest` (Testcontainers; os outros serviços simulados por eventos) e `ScheduledFlightTest`.

---

# (A1) 
Voos agendados: atribuir uma aeronave a uma rota numa data/hora (US212) e ver os voos de uma aeronave (US213), mais
os **contratos de estatísticas** que substituem os JOINs do monólito com `ScheduledFlight` (Aircraft US204/US206,
Routes US214, alertas do Maintenance US222). Voos **particionados por réplica** (chave = id, UUID), com GET
reencaminhado entre réplicas. Criar um voo valida a aeronave no Aircraft, a rota no Routes e os aeroportos no
Airports, e verifica a sobreposição de horários em **todos** os shards.

- Decisões de desenho: [`docs/Decisoes.md`](docs/Decisoes.md)
- Modelo de domínio: [`docs/FlightOps-DM.png`](docs/FlightOps-DM.png) ([fonte](docs/FlightOps-DM.puml))
- Sequências: [`docs/SD-criar-voo.png`](docs/SD-criar-voo.png) ([fonte](docs/SD-criar-voo.puml)), [`docs/SD-stats.png`](docs/SD-stats.png) ([fonte](docs/SD-stats.puml))
- Contratos com os outros componentes: [`../docs/Contratos-API.md`](../docs/Contratos-API.md) §4

## Arquitetura interna (DDD)
```
pt.isep.sidis.aisafe.flightops
├── domain/        ScheduledFlight (aggregate root, particionado), RouteSnapshot, FlightSchedule (VOs),
│                  FlightStatus, FlightConflictException (409), RequirementsNotMetException (422), repositório
├── application/   FlightCommandService (US212), FlightQueryService (US213, por id, reencaminhamento),
│                  FlightStatsService (contratos), FlightView/FlightStats (trocados entre réplicas), RemoteData
├── api/           ScheduledFlightController, InternalPeerController (/internal), ReplicaInfoController,
│                  GlobalExceptionHandler, ReplicaHeaders, DTOs
├── infrastructure/ peers (PeerClient, PeerFanOut), remote (Aircraft, Routes, Airports: round robin + failover +
│                  circuit breaker), security (JWT, mTLS), tls, audit, resilience  ← iguais aos outros componentes
└── bootstrap/     FlightBootstrapper (voos iniciais diferentes por réplica, coerentes com os outros componentes)
```

## API
| Método | Path | Papéis | US |
|--------|------|--------|----|
| POST | `/api/scheduled-flights` | ATCC | US212 — `{aircraftRegistration, routeId, date, time}` |
| GET | `/api/scheduled-flights/{id}` | ATCC | por id (reencaminhado; `ETag` = versão) |
| GET | `/api/scheduled-flights?aircraft=&page=&size=` | ATCC | US213 (todos os shards, por partida, HAL paginado, `size` ≤ 100) |
| GET | `/api/scheduled-flights/stats/by-aircraft` | ATCC, BO, SERVICE | contrato Aircraft (US204, US206) e Maintenance (US222) |
| GET | `/api/scheduled-flights/stats/by-route` | ATCC, BO, SERVICE | contrato Routes (US214) |
| GET | `/api/replica` | ADMIN, BO, ATCC, SERVICE | estado da réplica e dos circuit breakers |
| — | `/internal/scheduled-flights/**` | SERVICE | só entre réplicas (dados e somas locais) |

Erros em RFC 9457: 400 validação / id inválido · 401 · 403 · 404 (voo, aeronave ou rota; `partial` se um par não
respondeu) · 409 (aeronave não AVAILABLE, rota não ACTIVE, aeroporto não OPERATIONAL, **voo sobreposto** — indica
o voo e a réplica onde está) · 422 (alcance/lugares abaixo dos requisitos, **modelo não certificado** num aeroporto)
· 503 (Aircraft, Routes ou Airports em baixo; **par em baixo na verificação de sobreposição** com
`unavailableReplicas`). Cabeçalhos: `X-Served-By`, `X-Partial-Result`, `X-Unavailable-Replicas`, `X-Request-Id`.

## Como correr (2 réplicas)
```powershell
cd Projects/Assignment1
cd infra; docker compose up -d pg-flightops-r1 pg-flightops-r2; cd ..
.\scripts\run-flightops.ps1 -Replica 1 -Tls      # https://localhost:8061 (sem -Tls: http + chave de serviço)
.\scripts\run-flightops.ps1 -Replica 2 -Tls      # https://localhost:8062
```
Git Bash: `TLS=1 ./scripts/run-flightops.sh 1`. Para criar voos é preciso o Aircraft (8021/8022), o Routes
(8041/8042) e o Airports (8031/8032). Certificados: `COMPONENTS="flightops" bash infra/mtls/gerar-certificados.sh`.
Com pouca memória, arrancar com `JAVA_TOOL_OPTIONS="-Xmx192m -XX:+UseSerialGC -XX:TieredStopAtLevel=1"`.

| Réplica | App | BD | Voos iniciais (`SEED_SET`, datas relativas a hoje) |
|---------|-----|----|-----------------------------------------------------|
| r1 | 8061 | 5461 | CS-TVA LIS→OPO, OPO→LIS (−2 dias), LIS→OPO (+1); CS-TVB LIS→MAD (−1) |
| r2 | 8062 | 5462 | CS-TOA MAD→JFK (−3), MAD→LHR (+1); CS-TNB LIS→MAD (−5); CS-TVB LIS→FAO (+2) |

## Testes
`./mvnw test` → **24 testes** (H2, sem Docker): domínio (`ScheduledFlightTest`, sobreposição de intervalos), retry no reencaminhamento (`PeerFanOutTest`), US212
com Aircraft/Routes/Airports simulados (`FlightCommandServiceTest`), API completa (`FlightOpsApiIntegrationTest`) e
**duas réplicas reais** com os outros componentes simulados num servidor HTTP do JDK (`TwoReplicasDistributedTest`).

## Demonstração (verificada a 2026-10-14, HTTPS + mTLS)
Auth r1, Aircraft r1/r2, Airports r1/r2, Routes r1/r2, Maintenance r1, Flight Ops r1/r2:
1. CS-TVA LIS→OPO 2026-11-20 08:00 na r1 → 201 (chegada 08:55 pelo snapshot da duração da rota).
2. Mesma aeronave às 08:30 pedida à **r2** → 409 "already has flight … (stored on flightops-r1)".
3. CS-TVB (737-800) em MAD→JFK → 422 (alcance 5765 < 6000 km, lugares 150 < 200).
4. CS-TOA (A330-900) LIS→MAD na r2 → 201 (certificado em LIS e MAD).
5. CS-TNA (UNDER_MAINTENANCE no Aircraft) → 409.
6. GET do voo da r1 pedido à r2 → `X-Served-By: flightops-r1`; US213 da CS-TVA com 4 voos por ordem de partida.
7. **Contratos a funcionar**: Routes US214 `sortBy=popularity` → 200 com `usageCount`; Aircraft US204
   `top-utilized` e US206 `operational-hours` → 200; alertas do Maintenance → `flightHoursCheck: OK`.
8. flightops-r2 desligada → criar na r1 → **503** "Cannot confirm that aircraft CS-TVB is free"; estatísticas e
   US213 com `X-Partial-Result: true`; o US214 do Routes continua a responder.
9. Auditoria: `aisafe-flightops-r1[SERVICE]` no Aircraft, Routes e Airports, com o **mesmo `requestId`** nos três
   para o mesmo pedido de criação; `aisafe-routes-r1[SERVICE]` no Flight Ops (stats).
