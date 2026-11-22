# Maintenance — AISafe A2 (Event Sourcing + Saga por coreografia)

Templates e registos de manutenção (US115–US119, US217–US222). Dois padrões em destaque:

- **Event Sourcing** no registo de manutenção: não há tabela com o estado; o registo é reconstruído a partir dos seus
  eventos (`RecordEvent`: requested, started, cancelled, completed, categorized) num **event store** append-only
  (`maintenance_events`, PostgreSQL), com **concorrência otimista** (`UNIQUE(aggregate_id, version)`) e **snapshots**
  de 20 em 20 eventos. Histórico completo: `GET /api/v1/maintenance-records/{id}/history`; estado num instante
  passado: `GET /api/v1/maintenance-records/{id}?at=2026-11-17T10:00:00Z`.
- **Saga por coreografia** com o Aircraft (sem orquestrador): ver [`docs/SD-saga-manutencao-eventos.png`](docs/SD-saga-manutencao-eventos.png) ([fonte](docs/SD-saga-manutencao-eventos.puml))
  e o Desenho §6.6. Abrir responde **201 com o registo REQUESTED**; o Aircraft responde por evento → ONGOING, ou
  CANCELLED (recusa ou 30 s sem resposta — compensação). Concluir não precisa de compensação (*holds* no Aircraft).

| Lado | Onde | O quê |
|---|---|---|
| Escrita (dona da matrícula) | PostgreSQL | event store, templates (replicados), cópias locais `aircraft_ref`/`model_ref`, outbox/inbox, `AircraftSagaReplyHandler`, `RequestTimeoutJob` |
| Leitura | MongoDB + Redis | `record_view`, `record_history`, `template_view`, `fleet_view`, `flight_view`; alertas US222 calculados na leitura com cache Redis de 30 s invalidada por eventos |

Comandos: `maintenance.record.open|complete|categorize` (chave = matrícula; para um registo existente a matrícula
vem da projeção) e `maintenance.template.create` (chave = nome). Catálogo em [`../docs/Eventos.md`](../docs/Eventos.md).

## Verificado no sistema real (2026-11-17, Auth + Aircraft r1/r2 + Maintenance r1/r2)
1. Abrir na CS-TVA (pedido via r2, dona r1) → REQUESTED → ONGOING; CS-TVA UNDER_MAINTENANCE nas duas instâncias do
   Aircraft. Concluir → COMPLETED e CS-TVA volta a AVAILABLE. Histórico: `v0 requested → v1 started → v2 completed`.
2. Abrir na CS-TNB (IN_FLIGHT) → CANCELLED, "Rejected by Aircraft: Aircraft is IN_FLIGHT".
3. Aircraft r2 parado → abrir na CS-TVB → 30 s → CANCELLED (timeout). Aircraft r2 volta → processa `requested` e
   `cancelled` por ordem → CS-TVB AVAILABLE; a confirmação tardia é ignorada (registo continua CANCELLED).

## Testes
`MaintenanceSagaIntegrationTest` (5, Testcontainers: RabbitMQ, PostgreSQL, MongoDB, Redis; o Aircraft é simulado por
eventos) e `MaintenanceDomainTest` (8: reconstrução a partir dos eventos e de um snapshot, regras, compensação).
Do lado do Aircraft, `AircraftApiIntegrationTest` cobre o participante (holds, recusa, libertação).

## Correr
```powershell
cd infra; docker compose --profile infra --profile aircraft --profile maintenance --profile auth up -d; cd ..
.\scripts\deploy.ps1 -Services auth,aircraft,maintenance     # arranca e faz o replay dos eventos
```
Os diagramas `docs/SD-saga-criar-registo`, `SD-saga-concluir` e `SD-alertas` são do A1 (síncrono).

---

# (A1) 
Templates de manutenção e registos de manutenção das aeronaves (US115–US119, US217–US222). **Templates replicados**
em todas as réplicas (como os utilizadores do Auth e os modelos do Aircraft). **Registos particionados** por
réplica (chave = id, UUID), com GET reencaminhado entre réplicas e alterações executadas na réplica dona.
Abrir e concluir uma manutenção são **Sagas com compensação**: o registo vive aqui e o estado da aeronave vive no
Aircraft, sem transação comum.

- Decisões de desenho: [`docs/Decisoes.md`](docs/Decisoes.md)
- Modelo de domínio: [`docs/Maintenance-DM.png`](docs/Maintenance-DM.png) ([fonte](docs/Maintenance-DM.puml))
- Sequências (C4+1): [`docs/SD-saga-criar-registo.png`](docs/SD-saga-criar-registo.png) ([fonte](docs/SD-saga-criar-registo.puml)),
  [`docs/SD-saga-concluir.png`](docs/SD-saga-concluir.png) ([fonte](docs/SD-saga-concluir.puml)), [`docs/SD-alertas.png`](docs/SD-alertas.png) ([fonte](docs/SD-alertas.puml))
- Contratos com os outros componentes: [`../docs/Contratos-API.md`](../docs/Contratos-API.md) §1 e §5

## Arquitetura interna (DDD)
```
pt.isep.sidis.aisafe.maintenance
├── domain/        MaintenanceTemplate (aggregate, replicado; id derivado do nome), MaintenanceInterval, TemplateType,
│                  MaintenanceRecord (aggregate, particionado), RecordDetails, CompletionNotes, ComponentCategory,
│                  RecordStatus (ONGOING/COMPLETED/CANCELLED), RecordSearchCriteria, repositórios
├── application/   RecordCommandService (as duas Sagas, US217), RecordQueryService (reencaminhamento e agregação),
│                  ReportService (US117, US220–US222), TemplateService + TemplateReplicationService (LWW,
│                  anti-entropia), RecordView/TemplateState (trocados entre réplicas), RemoteData
├── api/           MaintenanceRecordController, MaintenanceTemplateController, InternalPeerController (/internal),
│                  ReplicaInfoController, GlobalExceptionHandler, ReplicaHeaders, DTOs
├── infrastructure/ peers (PeerClient, PeerFanOut), remote (Aircraft, Flight Ops: round robin + failover +
│                  circuit breaker), security (JWT, mTLS), tls, audit, resilience  ← iguais aos outros componentes
└── bootstrap/     MaintenanceBootstrapper (3 templates iguais em todas; registos diferentes por réplica)
```

## API
| Método | Path | Papéis | US |
|--------|------|--------|----|
| POST | `/api/maintenance-records` | TECH, SUPERVISOR | US115a — **Saga**: `{aircraftRegistration, templateId, description, startDate, expectedDurationMinutes, componentCategory}` |
| GET | `/api/maintenance-records/{id}` | TECH, SUPERVISOR, ATCC | por id (reencaminhado; `ETag` = versão) |
| PATCH | `/api/maintenance-records/{id}/complete` | TECH | US119 — **Saga**, `If-Match: "<versão>"`, `{notes, cost?, actualDurationMinutes?}` |
| PATCH | `/api/maintenance-records/{id}/component` | TECH, SUPERVISOR | US217 — `{componentCategory}` (na réplica dona) |
| GET | `/api/maintenance-records/aircraft/{reg}` | TECH, SUPERVISOR, ATCC | US116 (todos os shards) |
| GET | `/api/maintenance-records/search?aircraft=&component=&status=&from=&to=` | TECH, SUPERVISOR, ATCC | US218 |
| GET | `/api/maintenance-records/ongoing` | SUPERVISOR | US219 |
| GET | `/api/maintenance-records/fleet/maintenance-hours` | ATCC | US117 |
| GET | `/api/maintenance-records/reports/costs?type=AIRCRAFT\|MODEL` | ATCC | US220 |
| GET | `/api/maintenance-records/reports/turnaround-time` | SUPERVISOR | US221 |
| GET | `/api/maintenance-records/alerts` | ATCC, SUPERVISOR | US222 (calculado no pedido) |
| POST | `/api/maintenance-templates` | TECH, BO | US115 — `{templateName, templateType, flightHours?, calendarDays?, checklist, applicableModels}` |
| GET | `/api/maintenance-templates[/{id}]` | TECH, SUPERVISOR, BO | US115 |
| GET | `/api/replica` | ADMIN, BO, ATCC, SERVICE | estado da réplica e dos circuit breakers |
| — | `/internal/maintenance-records/**`, `/internal/maintenance-templates/**` | SERVICE | só entre réplicas |

Resultado da Saga no cabeçalho **`X-Aircraft-Status-Action`**: `SET_UNDER_MAINTENANCE`, `KEPT_UNDER_MAINTENANCE`,
`SET_AVAILABLE`, `UNCHANGED` (concluir um registo de uma aeronave que já não estava em manutenção) ou
`UNCHANGED_PEERS_UNAVAILABLE` (não se libertou a aeronave porque um shard não respondeu).

Erros em RFC 9457: 400 validação / `If-Match` em falta · 401 · 403 · 404 (registo ou aeronave; `partial` se um par
não respondeu) · 409 (aeronave IN_FLIGHT/INACTIVE, registo já concluído/cancelado, versão desatualizada, template
duplicado) · 422 (aeronave ou modelo inexistente, template não aplicável ao modelo) · 503 (Aircraft em baixo antes
da Saga, ou **Saga compensada**: corpo com `recordId` e `compensation`).
Cabeçalhos: `X-Served-By`, `X-Partial-Result`, `X-Unavailable-Replicas`, `X-Aircraft-Status-Action`, `X-Request-Id`.

## Como correr (2 réplicas)
```powershell
cd Projects/Assignment1
cd infra; docker compose up -d pg-maintenance-r1 pg-maintenance-r2; cd ..
.\scripts\run-maintenance.ps1 -Replica 1 -Tls      # https://localhost:8051 (sem -Tls: http + chave de serviço)
.\scripts\run-maintenance.ps1 -Replica 2 -Tls      # https://localhost:8052
```
Git Bash: `TLS=1 ./scripts/run-maintenance.sh 1`. Precisa do Aircraft (8021/8022) para abrir/concluir registos,
criar templates e calcular alertas; o Flight Ops (8061/8062) é opcional (horas de voo nos alertas).
Certificados: `COMPONENTS="maintenance" bash infra/mtls/gerar-certificados.sh`.

| Réplica | App | BD | Registos iniciais (`SEED_SET`) |
|---------|-----|----|--------------------------------|
| r1 | 8051 | 5451 | CS-TVA e CS-TVB (A-Check concluído), CS-TNA (C-Check **em curso**, coerente com o Aircraft) |
| r2 | 8052 | 5452 | CS-TOA (C-Check há 800 dias → alerta), CS-TNB (A-Check concluído) |

## Testes
`./mvnw test` → **39 testes** (H2, sem Docker): domínio (`MaintenanceDomainTest`), retry no reencaminhamento (`PeerFanOutTest`), as duas Sagas com o Aircraft
simulado (`MaintenanceSagaTest`), replicação LWW (`TemplateReplicationTest`), API completa
(`MaintenanceApiIntegrationTest`) e **duas réplicas reais com um Aircraft simulado** que guarda o estado das aeronaves
e regista os PATCH (`TwoReplicasDistributedTest`).

## Demonstração (verificada a 2026-10-14, HTTPS + mTLS: Auth r1, Aircraft r1/r2, Maintenance r1/r2)
1. Templates iguais nas duas réplicas; `ongoing` pedido à r2 mostra o C-Check da CS-TNA guardado na r1.
2. **Saga abrir**: registo para a CS-TOA (shard aircraft-r2) criado na maintenance-r1 → 201,
   `SET_UNDER_MAINTENANCE`; no Aircraft a CS-TOA passou de AVAILABLE v0 a UNDER_MAINTENANCE v1.
3. **Saga concluir** pedida à r2 → executada na r1 (`X-Served-By: maintenance-r1`), `SET_AVAILABLE`; aeronave AVAILABLE v2.
4. Dois registos em curso da CS-TNB (um em cada réplica): concluir o primeiro → `KEPT_UNDER_MAINTENANCE`.
5. **Compensação real**: Aircraft todo desligado e concluir o segundo → 503 "The record was reopened (ONGOING)";
   registo de volta a ONGOING (v2). Aircraft religado, repetir com `If-Match: "2"` → `SET_AVAILABLE`.
6. Template criado na r1 aparece na r2; com a r2 em baixo, template "Daily Check" criado na r1 → ao religar, a r2
   regista "Anti-entropy … 1 maintenance template(s) created/updated".
7. r2 desligada → pesquisa na r1 com `X-Partial-Result: true` e `X-Unavailable-Replicas: https://localhost:8052`.
8. Relatórios de custos por modelo e horas de manutenção agregados; alertas com o Flight Ops em baixo →
   `flightHoursCheck: UNAVAILABLE` (só por dias), CS-TOA C-Check "CALENDAR_DAYS (799 ≥ 730)", PR-AXA (INACTIVE) excluída.
9. PR-AXA (INACTIVE) → 409; matrícula inexistente → 422; modelo inexistente num template → 422.
10. Auditoria do Aircraft: `principal=aisafe-maintenance-r1[SERVICE] method=PATCH resource=/api/aircrafts/CS-TNB/status`.
