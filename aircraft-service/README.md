# Aircraft — AISafe A2 (CQRS, serviço de referência)

Modelos de aeronave e aeronaves (US101–US105, US201–US206). É o **primeiro serviço feito de ponta a ponta em CQRS**
e serve de modelo aos outros. Desenho geral: [`../docs/Desenho-Arquitetura.md`](../docs/Desenho-Arquitetura.md) ·
eventos e comandos: [`../docs/Eventos.md`](../docs/Eventos.md) · biblioteca: [`../aisafe-messaging/README.md`](../aisafe-messaging/README.md).

## Como funciona

```
 cliente ──HTTP──► qualquer instância
                     │ POST/PATCH (AircraftCommandController)
                     │   CommandGateway: dona = hash(matrícula | nome do modelo) mod 2
                     ▼
              aisafe.commands ──► aircraft.commands.<dona> ──► instância dona (CommandHandler)
                                                                 │ transação: agregado (PostgreSQL) + evento (outbox)
                                                                 ▼
                     ◄── resposta (≤ 3 s: 201/200/4xx; senão 202)   OutboxRelay ──► aisafe.events
                                                                                    │ aircraft.aircraft.* / aircraft.model.*
                     ┌──────────────────────────────────────────────────────────────┤ (fila por instância)
                     ▼                                                              ▼
       AircraftProjector → MongoDB (aircraft_view, model_view)        ModelReplicaProjector → modelos no PostgreSQL
       GETs (AircraftController) leem daqui, em qualquer instância     (todas as instâncias de escrita têm os modelos)
```

| Lado | Onde | Classes |
|---|---|---|
| Escrita | PostgreSQL da instância | `command/` (handlers, eventos, error mapper, réplica dos modelos), `application/AircraftCommandService`, `AircraftModelService`, `bootstrap/` |
| Leitura | MongoDB da instância | `query/` (documentos, projetor), `application/AircraftQueryService`, `FleetReportService` |
| API | — | `AircraftCommandController`, `AircraftModelCommandController` (escrita) · `AircraftController`, `AircraftModelController` (leitura) |

## Respostas da API de escrita
| Situação | Resposta |
|---|---|
| A dona aplicou o comando a tempo | `201`/`200` com a representação, `X-Command-Id`, `X-Command-Owner` |
| A dona recusou (regra de negócio) | `400`/`404`/`409`/`422`, como antes (`AircraftCommandErrorMapper`) |
| A dona não respondeu em 3 s (em baixo ou lenta) | `202 Accepted` + `Location: /api/v1/commands/{id}` — o comando está na fila durável da dona |
| Broker indisponível | `503` |

`GET /api/v1/commands/{id}` → `PENDING` / `DONE` / `REJECTED` (Redis da instância, 15 min).
Nas leituras, `X-Projection-Version` = versão do agregado que esta instância já conhece (consistência eventual).

## Dados iniciais
Cada instância de escrita grava os 4 modelos (todas precisam deles) e semeia **só as aeronaves de que é dona**,
publicando os eventos — as projeções de todas as instâncias ficam com a frota completa (CS-TVA e CS-TNA na r1;
CS-TVB, CS-TOA, CS-TNB e PR-AXA na r2).

## Correr
```powershell
cd infra; docker compose --profile infra --profile aircraft --profile auth up -d; cd ..
.\scripts\run.ps1 -Service auth -Replica 1
.\scripts\run.ps1 -Service aircraft -Replica 1        # 8021, modo all
.\scripts\run.ps1 -Service aircraft -Replica 2        # 8022
# só leitura / só escrita (o perfil Spring do papel exclui a BD do outro lado):
.\scripts\run.ps1 -Service aircraft -Replica 1 -Role query
```

## Verificado no sistema real (2026-11-17)
- Frota completa visível na r1 e na r2 (cada *seed* publicado pela sua dona).
- `POST CS-NEW` para a r1 → executado pela r2 (`X-Command-Owner: aircraft-r2`, `storedOn: aircraft-r2`), visível nas duas.
- r2 parada → `POST CS-PND` para a r1 → `202` + `PENDING`; a mensagem ficou em `aircraft.commands.2` (quorum,
  0 consumidores). r2 arrancada → comando aplicado (`DONE`, 201) e CS-PND visível nas duas. Repetir → `409`.
- Instância `query` sem PostgreSQL: arranca, serve os GET a partir do Mongo, `POST` → 405.

## Testes
`AircraftApiIntegrationTest` (15) corre contra RabbitMQ, PostgreSQL, MongoDB e Redis reais (Testcontainers), com
esta instância como dona 1 de 2: chaves da dona 1 → 201/200, da dona 2 → 202. Mais 28 testes de domínio e de
relatórios. `../mvnw -pl aircraft-service -am verify`.

## Projeções de outros contextos e `/api/v2/unicorns`
- `flight_activity`, `maintenance_activity`, `route_view` (de `flightops.flight.*`, `maintenance.record.*`,
  `routes.route.*`) alimentam US203/US204/US206 sem chamar ninguém.
- `GET /api/v2/unicorns`: humor de cada avião, calculado na leitura (depende da hora) e guardado 30 s no Redis
  (`X-Cache`). Regras e exemplo real em `../docs/Eventos.md`. Verificado no sistema real: 9 aviões, 4 humores, 2.ª
  chamada `HIT`.
- Participante da Saga de manutenção (`command/MaintenanceSagaParticipant`, *holds*).
- Os diagramas em `docs/SD-*.puml` são do A1 (síncrono); o modelo de domínio `Aircraft-DM` mantém-se.
