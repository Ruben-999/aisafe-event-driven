# Catálogo de eventos e comandos

> Contrato entre serviços no A2. **Mudar um evento publicado obriga a atualizar este ficheiro, o pacto
> (`contracts/pacts/`) e a avisar quem o consome.** Os pactos atuais e quem os verifica: [`contracts/pacts/README.md`](../contracts/pacts/README.md). Envelope comum e regras em `docs/Desenho-Arquitetura.md` §6.2;
> biblioteca em `aisafe-messaging/README.md`.

## Regras comuns

- **Exchange:** `aisafe.events` (topic). Routing key = `eventType` = `<contexto>.<agregado>.<evento>`.
- **Payload = estado completo do agregado depois da alteração** (*event-carried state transfer*). Um consumidor só
  precisa do último evento de cada agregado: faz *upsert* se `aggregateVersion` for maior do que a que tem e ignora o
  resto. Isto torna as projeções idempotentes e tolerantes a duplicados e a reordenação (retry).
- `aggregateVersion` = versão JPA (`@Version`) do agregado depois da alteração (modelos: `revision`).
- Todos os eventos têm `schemaVersion: 1`. Só se acrescentam campos opcionais; os consumidores ignoram campos que não
  conhecem (*tolerant reader*: `@JsonIgnoreProperties(ignoreUnknown = true)`).
- Datas: `LocalDate` → `"2026-11-17"`, `LocalTime` → `"08:30:00"`, `Instant` → ISO-8601 UTC.
- Exemplos completos de cada payload em `contracts/examples/<eventType>.json` (para testar consumidores antes de o
  produtor existir).

## Visão geral: quem consome o quê

| Evento (padrão) | Produtor | Consumidores e para quê |
|---|---|---|
| `aircraft.model.*` | Aircraft | Aircraft (cópia dos modelos em todas as instâncias de escrita) · Airports (validar certificação US106a) · Flight Ops (alcance, US212) · Maintenance (modelos dos templates US115) |
| `aircraft.aircraft.*` | Aircraft | Aircraft leitura (projeção, unicorns) · Flight Ops (validar aeronave US212) · Maintenance (aeronave, Saga) |
| `airports.airport.*` | Airports | Airports leitura · Routes (coordenadas e estado, US110/US209) · Flight Ops (estado e certificações, US212) |
| `routes.route.*` | Routes | Routes leitura · Flight Ops (validar rota US212) · Aircraft (rotas compatíveis US204) · Airports (nº de rotas US210) |
| `maintenance.template.*` | Maintenance | Maintenance (cópia dos templates em todas as instâncias de escrita) |
| `maintenance.record.*` | Maintenance | Maintenance leitura · **Aircraft (Saga)** · Aircraft leitura (unicorns: manutenção em atraso) |
| `flightops.flight.*` | Flight Ops | Flight Ops leitura · Aircraft (horas de operação US206, unicorns) · Routes (popularidade US214) · Maintenance (horas de voo US222) |
| `auth.user.*` | Auth | Auth (a outra instância; replicação total com LWW) |
| `<serviço>.command.*` | todos | o próprio serviço, lado de leitura (estado dos comandos, `GET /api/v1/commands/{id}`) |

---

## Aircraft

| Evento | Quando | aggregateId |
|---|---|---|
| `aircraft.model.registered` | US101/US202 — modelo criado | nome do modelo |
| `aircraft.model.specs-updated` | US201 — especificações alteradas | nome do modelo |
| `aircraft.aircraft.registered` | US102 — aeronave registada | matrícula |
| `aircraft.aircraft.status-changed` | US105 — estado alterado por um utilizador | matrícula |
| `aircraft.aircraft.maintenance-started` | Saga: aeronave passou a UNDER_MAINTENANCE por causa de um registo | matrícula |
| `aircraft.aircraft.maintenance-rejected` | Saga: a aeronave não pode entrar em manutenção | matrícula |
| `aircraft.aircraft.released` | Saga: terminou a última manutenção (concluída ou cancelada) → AVAILABLE | matrícula |

Payload `aircraft.model.*`:
```json
{ "modelName": "A320", "manufacturer": "Airbus", "standardCapacity": 180, "fuelCapacity": 24210.0,
  "maximumRange": 6100.0, "cruisingSpeed": 828.0, "image": null }
```

Payload `aircraft.aircraft.*` (os da Saga acrescentam `maintenanceRecordId` e, no `maintenance-rejected`, `reason`):
```json
{ "registrationNumber": "CS-TVA", "modelName": "A320", "manufacturer": "Airbus", "manufacturingDate": "2018-05-03",
  "seatingCapacity": 174, "maximumRange": 6100.0, "status": "AVAILABLE" }
```

## Airports

| Evento | Quando | aggregateId |
|---|---|---|
| `airports.airport.registered` | US106 | código IATA |
| `airports.airport.updated` | US106a (certificação), US109 (estado), US207 (instalação/foto), US208 (detalhes) | código IATA |

Payload (o estado completo; `change` diz o que mudou, para logs):
```json
{ "iataCode": "OPO", "name": "Francisco Sá Carneiro", "city": "Porto", "country": "Portugal", "region": "Europe",
  "timezone": "Europe/Lisbon", "latitude": 41.2481, "longitude": -8.6814, "status": "OPERATIONAL",
  "certifiedModels": [ { "manufacturer": "Airbus", "modelName": "A320" } ],
  "runways": [ { "name": "17/35", "length": 3480.0, "orientation": "17" } ], "change": "CERTIFY_MODEL" }
```

## Routes

| Evento | Quando | aggregateId |
|---|---|---|
| `routes.route.created` | US110 | id da rota |
| `routes.route.updated` | US112 (detalhes e/ou estado) | id da rota |

```json
{ "id": "6f2c8a3e-...", "originIata": "LIS", "destinationIata": "OPO", "distanceKm": 274.1,
  "estimatedFlightTimeMinutes": 55, "minimumRangeKm": 1000.0, "minimumCapacity": 120, "status": "ACTIVE" }
```

## Maintenance

| Evento | Quando | aggregateId |
|---|---|---|
| `maintenance.template.created` | US115 | id do template |
| `maintenance.record.requested` | US115a — pedido de abertura (início da Saga); registo REQUESTED | id do registo |
| `maintenance.record.started` | Saga: o Aircraft aceitou → registo ONGOING | id do registo |
| `maintenance.record.cancelled` | Saga: o Aircraft recusou ou não respondeu em 30 s → compensação | id do registo |
| `maintenance.record.completed` | US119 | id do registo |
| `maintenance.record.categorized` | US217 | id do registo |

O registo de manutenção usa **Event Sourcing** (Desenho §6.5): estes eventos são também os do *event store*
(lá guardam só os dados do evento; aqui levam o estado completo do registo depois dele). Estados: `REQUESTED` →
`ONGOING` → `COMPLETED`, ou `REQUESTED` → `CANCELLED`. Não há `reopened`: a conclusão não precisa de compensação
porque o Aircraft liberta sempre a aeronave (ver *holds*, Desenho §6.6).

Template:
```json
{ "id": "…", "name": "A-Check A320", "type": "A_CHECK", "flightHours": 600, "calendarDays": 90,
  "checklist": ["Inspect landing gear"], "applicableModels": ["A320"] }
```

Registo:
```json
{ "id": "…", "aircraftRegistration": "CS-TVA", "modelName": "A320", "templateId": "…", "description": "A-check",
  "startDate": "2026-11-17", "expectedDurationMinutes": 480, "component": "LANDING_GEAR", "status": "ONGOING",
  "completionDate": null, "completionNotes": null, "cost": null, "actualDurationMinutes": null,
  "aircraftFlightHoursAtCompletion": null, "cancellationReason": null }
```

## Flight Ops

| Evento | Quando | aggregateId |
|---|---|---|
| `flightops.flight.scheduled` | US212 | id do voo |
| `flightops.flight.status-changed` | mudança de estado (DELAYED, IN_FLIGHT, COMPLETED, CANCELED) | id do voo |

```json
{ "id": "…", "aircraftRegistration": "CS-TVA", "aircraftModel": "A320", "routeId": "…", "originIata": "LIS",
  "destinationIata": "OPO", "date": "2026-11-20", "time": "08:00:00", "estimatedFlightTimeMinutes": 55,
  "arrival": "2026-11-20T08:55:00", "status": "SCHEDULED" }
```

## Auth

| Evento | Quando | aggregateId |
|---|---|---|
| `auth.user.changed` | utilizador criado ou ativado/desativado | username |

```json
{ "username": "atcc", "passwordHash": "$2a$10$…", "role": "ATCC", "enabled": true,
  "updatedAt": "2026-11-17T10:00:00Z", "originInstance": "auth-r1" }
```
Consumidor: a outra instância do Auth aplica com *last-writer-wins* (`updatedAt`, desempate por `originInstance`).

## Estado dos comandos (todos os serviços)

`<serviço>.command.completed` e `<serviço>.command.rejected`, publicados pela biblioteca; aggregateId = commandId.
```json
{ "commandId": "…", "commandType": "aircraft.aircraft.register", "state": "DONE", "httpStatus": 201,
  "aggregateId": "CS-TVA", "message": null }
```

---

## Comandos (`aisafe.commands`, routing key `<serviço>.<dona>`)

A dona é `Partitioner.ownerOf(chave)`. A instância que recebe o pedido HTTP calcula a chave; quando o pedido só traz
um id que não é a chave (ex. `PATCH /maintenance-records/{id}`), **obtém a chave da sua projeção de leitura** (que tem
todos os agregados). Se o agregado ainda não estiver na projeção → 404.

| Comando | Endpoint | Chave de partição |
|---|---|---|
| `aircraft.model.register` | `POST /api/v1/aircraft-models` | nome do modelo |
| `aircraft.model.update-specs` | `PUT /api/v1/aircraft-models/{name}/specifications` | nome do modelo |
| `aircraft.aircraft.register` | `POST /api/v1/aircrafts` | matrícula (maiúsculas) |
| `aircraft.aircraft.change-status` | `PATCH /api/v1/aircrafts/{reg}/status` | matrícula |
| `airports.airport.register` | `POST /api/v1/airports` | código IATA |
| `airports.airport.change` | `POST/PATCH /api/v1/airports/{iata}/...` (tipo em `change`) | código IATA |
| `routes.route.create` | `POST /api/v1/routes` | **id da rota = UUID determinístico do par** `nameUUIDFromBytes("route:LIS-OPO")` |
| `routes.route.update` | `PATCH /api/v1/routes/{id}` | id da rota |
| `maintenance.template.create` | `POST /api/v1/maintenance-templates` | nome do template |
| `maintenance.record.open` | `POST /api/v1/maintenance-records` | matrícula |
| `maintenance.record.complete` / `.categorize` | `PATCH /api/v1/maintenance-records/{id}/...` | matrícula (da projeção) |
| `flightops.flight.schedule` | `POST /api/v1/scheduled-flights` | matrícula |
| `flightops.flight.change-status` | `PATCH /api/v1/scheduled-flights/{id}/status` | matrícula (do índice local voo → matrícula, alimentado por `flightops.flight.*`: as instâncias `flightops-cmd` não têm lado de leitura) |

O Auth não usa comandos: cada instância aceita escritas e replica por `auth.user.changed` (AP + LWW, Desenho §6.7).

**Rotas — porquê o id determinístico:** o par origem-destino é único. Com `id = UUID(par)`, todos os pedidos sobre a
mesma rota (criar, alterar) vão para a mesma dona, e duas criações do mesmo par nas duas instâncias geram o mesmo id
→ a dona recusa a segunda (409). Os *seeds* do Routes usam a mesma função (`route:`; no A1 era `seed:`), por isso
o id de LIS→OPO é sempre `61355009-2d63-3632-8013-2c8e5a3d68a2`, em qualquer instância e em `contracts/examples`.

---

## API v2 — `GET /api/v2/unicorns` (Aircraft, lado de leitura)

Humor de cada avião, pedido obrigatório do enunciado. **Não há modelo de escrita**: é uma vista que só existe no lado de
leitura e junta três contextos através das suas projeções locais (`aircraft_view`, `maintenance_activity` de
`maintenance.record.*`, `flight_activity` de `flightops.flight.*`). Como depende da hora atual, é calculada na
leitura e fica 30 s no Redis (`X-Cache: HIT|MISS`), invalidada por eventos.

| Humor | Emoji | Regra (a primeira que se aplica) |
|---|---|---|
| `SLEEPY` | 😴 | aeronave INACTIVE |
| `GRUMPY` | 😾 | UNDER_MAINTENANCE, ou nenhuma manutenção concluída nos últimos 30 dias |
| `EXCITED` | 🤩 | IN_FLIGHT |
| `TIRED` | 🥱 | 3 ou mais voos não cancelados nas próximas 24 h |
| `HAPPY` | 🦄 | caso contrário |

Exemplo real (para o *mock server* do Postman): `contracts/examples/api-v2-unicorns.json`.
```json
{ "computedAt": "2026-11-17T03:04:56Z",
  "unicorns": [ { "registrationNumber": "CS-TVA", "modelName": "737-800", "aircraftStatus": "AVAILABLE",
                  "mood": "HAPPY", "emoji": "🦄", "reasons": ["Maintained, available and not overworked"],
                  "flightsNext24h": 0, "lastMaintenance": "2026-11-17" } ] }
```
