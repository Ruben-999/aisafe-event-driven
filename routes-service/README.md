# Routes — AISafe A2 (CQRS)

Rotas e histórico de alterações (US110–US114, US209, US214–US216). Segue o modelo do Aircraft (serviço de
referência). Desenho geral: [`../docs/Desenho-Arquitetura.md`](../docs/Desenho-Arquitetura.md) · eventos e comandos:
[`../docs/Eventos.md`](../docs/Eventos.md) · contratos: [`../contracts/pacts/`](../contracts/pacts/README.md).

## Como funciona

```
 cliente ──HTTP──► qualquer instância
                     │ POST/PATCH (RouteCommandController)
                     │   id = UUID("route:ORIG-DEST")   dona = hash(id) mod 2
                     ▼
              aisafe.commands ──► routes.commands.<dona> ──► instância dona (RouteCommandHandlers)
                                                              │ transação: rota + histórico (PostgreSQL) + evento (outbox)
                     ◄── 201/200/4xx (≤ 3 s) ou 202 ──────────┘
                                                              OutboxRelay ──► aisafe.events  routes.route.*
                                                                                │ (uma fila por instância)
          ┌─────────────────────────────────────────────────────────────────────┼──────────────────────────────┐
          ▼                                                                     ▼                              ▼
 RouteProjector → MongoDB route_view (com histórico)          Flight Ops (US212)      Aircraft (US203) · Airports (US210)

 Eventos de outros serviços que o Routes consome (cópias locais — substituem o REST do A1):
   airports.airport.*  → AirportReplicaProjector  → PostgreSQL airport_ref   (escrita: existe? OPERATIONAL? coordenadas, US110)
   airports.airport.*  → AirportCatalogProjector  → MongoDB airport_catalog  (leitura: 404 em US209/US216)
   flightops.flight.*  → FlightUsageProjector     → MongoDB flight_usage     (leitura: popularidade, US214)
```

| Lado | Onde | Classes |
|---|---|---|
| Escrita | PostgreSQL da instância | `command/` (handlers, tipos de eventos, error mapper), `command/reference/` (cópia dos aeroportos), `application/RouteCommandService`, `RouteEventPayload`, `bootstrap/` |
| Leitura | MongoDB da instância | `query/` (documentos e projetores), `application/RouteQueryService`, `application/network/` (US209, US214–US216) |
| API | — | `RouteCommandController` (escrita) · `RouteController` (leitura) |

**O id determinístico do par.** O par origem-destino é único. Com `id = UUID.nameUUIDFromBytes("route:LIS-OPO")`,
todos os pedidos sobre a mesma rota vão para a mesma dona, e duas criações do mesmo par em instâncias diferentes geram
o mesmo id: a dona recusa a segunda (`409`). A unicidade passa a ser uma verificação local — no A1 era preciso
perguntar a todos os pares (e com um par em baixo a verificação ficava parcial).

**O que mudou em relação ao A1:**

| A1 (síncrono) | A2 (este serviço) |
|---|---|
| Id aleatório; unicidade do par verificada em todos os pares (`X-Uniqueness-Check: partial` se um falhasse) | Id do par → unicidade local e exata na dona |
| US110: `GET /api/airports/{iata}` ao Airports (sem ele → 503, não se criavam rotas) | Cópia local dos aeroportos (`airports.airport.*`) |
| US214 por popularidade: `GET stats/by-route` ao Flight Ops (sem ele → 503) | Projeção local dos voos (`flightops.flight.*`); cancelados não contam |
| `GET` local → senão *fan-out* para os pares | Projeção `route_view` (com o histórico US111) em todas as instâncias |

## Respostas da API de escrita
| Situação | Resposta |
|---|---|
| A dona aplicou o comando a tempo | `201`/`200` com a representação, `X-Command-Id`, `X-Command-Owner` |
| A dona recusou | `400` (dados), `404`, `409` (par já existe, estado igual), `422` (aeroporto desconhecido ou não operacional) |
| A dona não respondeu em 3 s | `202 Accepted` + `Location: /api/v1/commands/{id}` |
| Broker indisponível | `503` |

## Eventos publicados
`routes.route.created` (US110) e `routes.route.updated` (US112). Payload = estado completo da rota
(`RouteEventPayload`: os campos do contrato + `history`, que os outros serviços ignoram). `aggregateVersion` = versão JPA.

## Dados iniciais
Cada instância de escrita semeia **só as rotas de que é dona** (hash do id do par) e publica `routes.route.created`:
LIS-OPO, OPO-LIS, LIS-FAO, MAD-LHR e MAD-JFK na r1; LIS-MAD e LHR-JFK na r2. OPO→MAD fica de fora para ser criada na
demonstração. As distâncias já vêm calculadas, por isso o arranque não depende dos eventos do Airports.

## Correr
```powershell
cd infra; docker compose --profile infra --profile routes --profile airports --profile auth up -d; cd ..
.\scripts\run.ps1 -Service auth -Replica 1
.\scripts\run.ps1 -Service airports -Replica 1   # os aeroportos chegam à cópia local do Routes por eventos
.\scripts\run.ps1 -Service routes -Replica 1     # 8041
.\scripts\run.ps1 -Service routes -Replica 2     # 8042
```

## Testes
- `RouteApiIntegrationTest` (11) contra RabbitMQ, PostgreSQL, MongoDB e Redis reais (Testcontainers), dona 1 de 2:
  id determinístico (igual ao de `contracts/examples`), `409` do par repetido, `422` com aeroporto desconhecido e aceite
  depois de o evento chegar, aeroporto fechado com evento atrasado ignorado, `202` para a dona 2, histórico, popularidade
  sem os voos cancelados, alternativas e o evento publicado com os campos do contrato.
- `RouteCommandServiceTest` (6), `FlightRouteTest` (9), `MinStopsRouteSearchTest` (3).
- Pact (`contract/`): consumidor de `airports.airport.*` e `flightops.flight.*`; produtor de `routes.route.*`
  (verifica o pacto do Airports). Ver [`../contracts/pacts/README.md`](../contracts/pacts/README.md).

`../mvnw -pl routes-service -am verify`

Os diagramas `docs/SD-*.puml` são do A1 (síncrono); o modelo de domínio `Routes-DM` mantém-se.
