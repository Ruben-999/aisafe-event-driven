# Airports — AISafe A2 (CQRS)

Aeroportos, pistas, certificações de modelos, instalações e fotos (US106–US109, US106a, US207, US208, US210, US211).
Segue o modelo do Aircraft (serviço de referência). Desenho geral: [`../docs/Desenho-Arquitetura.md`](../docs/Desenho-Arquitetura.md)
· eventos e comandos: [`../docs/Eventos.md`](../docs/Eventos.md) · contratos: [`../contracts/pacts/`](../contracts/pacts/README.md).

## Como funciona

```
 cliente ──HTTP──► qualquer instância
                     │ POST/PATCH (AirportCommandController)
                     │   CommandGateway: dona = hash(código IATA) mod 2
                     ▼
              aisafe.commands ──► airports.commands.<dona> ──► instância dona (AirportCommandHandlers)
                                                                │ transação: aeroporto (PostgreSQL) + evento (outbox)
                     ◄── 201/200/4xx (≤ 3 s) ou 202 ────────────┘
                                                                OutboxRelay ──► aisafe.events  airports.airport.*
                                                                                  │ (uma fila por instância)
          ┌───────────────────────────────────────────────────────────────────────┼──────────────────────────┐
          ▼                                                                       ▼                          ▼
 AirportProjector → MongoDB airport_view                 Routes (cópia local, US110)      Flight Ops (US212)
 GETs (AirportController) em qualquer instância

 Eventos de outros serviços que o Airports consome (cópias locais — substituem o REST do A1):
   aircraft.model.*  → AircraftModelReplicaProjector → PostgreSQL aircraft_model_ref  (validar a certificação US106a)
   routes.route.*    → RouteCountProjector           → MongoDB route_ref               (aeroportos mais movimentados US210)
```

| Lado | Onde | Classes |
|---|---|---|
| Escrita | PostgreSQL da instância | `command/` (handlers, tipos de eventos, error mapper), `command/reference/` (cópia dos modelos), `application/AirportCommandService`, `AirportCommand`, `AirportEventPayload`, `bootstrap/` |
| Leitura | MongoDB da instância | `query/` (documentos e projetores), `application/AirportQueryService`, `AirportStatsService` |
| API | — | `AirportCommandController` (escrita) · `AirportController` (leitura) |

**O que mudou em relação ao A1:**

| A1 (síncrono) | A2 (este serviço) |
|---|---|
| Escrita reencaminhada por REST para a réplica dona (`/internal/airports/{iata}/commands`) | Comando `airports.airport.register` / `airports.airport.change` pelo broker para a dona; `202` se ela estiver em baixo |
| `GET` local → senão *fan-out* para os pares (respostas parciais) | `GET` lido da projeção `airport_view`, que todas as instâncias montam a partir de todos os eventos |
| US106a: `GET /api/aircraft-models/{n}` ao Aircraft (503 se em baixo) | Cópia local dos modelos (`aircraft.model.*`): a certificação valida-se sem o Aircraft |
| US210: `GET /api/routes/stats/by-airport` ao Routes | Projeção local das rotas (`routes.route.*`): o relatório funciona com o Routes em baixo |

## Respostas da API de escrita
| Situação | Resposta |
|---|---|
| A dona aplicou o comando a tempo | `201`/`200` com a representação, `X-Command-Id`, `X-Command-Owner` |
| A dona recusou (regra de negócio) | `400`/`404`/`409`/`422`, os mesmos códigos do A1 (`AirportCommandErrorMapper`) |
| A dona não respondeu em 3 s (em baixo ou lenta) | `202 Accepted` + `Location: /api/v1/commands/{id}` — o comando está na fila durável da dona |
| Broker indisponível | `503` |

Leituras: `X-Projection-Version` = versão do aeroporto que esta instância já conhece (consistência eventual).

**Certificação com dados ligeiramente atrasados:** um modelo acabado de registar no Aircraft pode ainda não ter chegado
à cópia local (milissegundos). Nesse caso a certificação é recusada com `422` e basta repetir. É a escolha AP do
Desenho §7: validar com uma cópia local em vez de depender do Aircraft estar no ar.

## Eventos publicados
`airports.airport.registered` (US106) e `airports.airport.updated` (US106a, US109, US207, US208). Payload = estado
completo do aeroporto (`AirportEventPayload`) + `change` (o que mudou). `aggregateVersion` = versão JPA do aeroporto.

## Dados iniciais
Cada instância de escrita semeia **só os aeroportos de que é dona** (hash do código IATA) e publica os eventos:
OPO, LIS, FAO, MAD e LHR na r1; JFK na r2. As projeções de todas as instâncias — e as cópias locais do Routes e do
Flight Ops — ficam com todos os aeroportos (o `deploy.ps1` faz o *replay* da outbox para quem arrancou depois).

## Correr
```powershell
cd infra; docker compose --profile infra --profile airports --profile auth up -d; cd ..
.\scripts\run.ps1 -Service auth -Replica 1
.\scripts\run.ps1 -Service airports -Replica 1        # 8031, modo all
.\scripts\run.ps1 -Service airports -Replica 2        # 8032
.\scripts\run.ps1 -Service airports -Replica 1 -Role query   # só leitura (sem PostgreSQL)
```

## Testes
- `AirportApiIntegrationTest` (12) contra RabbitMQ, PostgreSQL, MongoDB e Redis reais (Testcontainers), com esta
  instância como dona 1 de 2: códigos da dona 1 → 201/200, da dona 2 → 202; eventos do Aircraft e do Routes simulados
  no broker (certificação com a cópia local, US210 com duplicados ignorados).
- `AirportDomainTest` (14): regras do agregado.
- Pact (`contract/`): consumidor de `routes.route.*` e `aircraft.model.*`; produtor de `airports.airport.*`
  (verifica o pacto do Routes). Ver [`../contracts/pacts/README.md`](../contracts/pacts/README.md).

`../mvnw -pl airports-service -am verify`

Os diagramas `docs/SD-*.puml` são do A1 (síncrono); o modelo de domínio `Airports-DM` mantém-se.
