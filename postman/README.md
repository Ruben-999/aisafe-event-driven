# Testes de Integração — Postman (AISafe A2)

Suite de testes ponta-a-ponta para o sistema distribuído AISafe A2 (14 instâncias JVM + cluster RabbitMQ + PostgreSQL /
MongoDB / Redis por instância).

- **Coleção:** [`AISafe-A2.postman_collection.json`](AISafe-A2.postman_collection.json)
- **Ambiente:** [`AISafe-A2.postman_environment.json`](AISafe-A2.postman_environment.json)

## O que a coleção valida

| Pasta | Cenários e padrões demonstrados |
|---|---|
| **01. Saúde e Observabilidade** | `/actuator/health` nas réplicas (incl. `flightops-cmd` e `flightops-qry`) e métricas `/actuator/prometheus` (`aisafe_outbox_pending`, HTTP, JVM) |
| **02. Auth — Login e Replicação AMQP (LWW)** | Login dos 5 papéis em `auth-r1`; criação de utilizador em `auth-r1` → login por *polling* em `auth-r2` (`auth.user.changed`); desativação em `auth-r2` → `401` em `auth-r1` |
| **03. Aircraft — CQRS e Encaminhamento à Dona** | Registo de modelo e aeronave via `aircraft-r1` (`X-Command-Id`, `X-Command-Owner`), estado `DONE` em `GET /api/v1/commands/{id}` no Redis de `aircraft-r2`, leitura da projeção MongoDB em `aircraft-r2` (`X-Projection-Version`), unicidade local (`409`) |
| **04. Airports — CQRS e Cópia Local de Modelos** | Registo de aeroporto em `airports-r1`, certificação do modelo recém-criado em `airports-r2` (validado contra cópia local alimentada por `aircraft.model.registered`, sem HTTP ao Aircraft) e leitura na projeção MongoDB |
| **05. Routes — CQRS, ID Determinístico e Projeções Cruzadas** | Criação de rota `LIS → <novo IATA>` em `routes-r1` (cópia local de `airports.airport.*` + distância Haversine), duplicado em `routes-r2` → `409` (UUID determinístico), leitura em `routes-r2`, atualização assíncrona de US210 (`airports/statistics/busiest`) e US203 (`aircrafts/{reg}/compatible-routes`) |
| **06. Flight Ops — CQRS em Processos Separados (`cmd` vs `qry`)** | Agendamento de voo em `flightops-cmd-r1` (validado contra cópias locais de Aircraft/Airports/Routes), sobreposição recusada em `flightops-cmd-r2` (`409`), leitura nas instâncias `flightops-qry-r1/r2` (só MongoDB), propagação para US206 (Aircraft) e US214 (Routes), alteração de estado (`DELAYED`) |
| **07. Maintenance — Event Sourcing e Saga por Coreografia** | Criação de template, abertura de registo (`201 REQUESTED`) → *polling* até `ONGOING` e aeronave `UNDER_MAINTENANCE` no Aircraft, categorização (`PATCH .../component`), conclusão (`If-Match` → `COMPLETED`) → aeronave libertada (`AVAILABLE`), auditoria `GET .../history`, consulta temporal `?at=<instante>`, e cenário de recusa da Saga com compensação (`CS-TNB` em voo → `CANCELLED`) |
| **08. Resiliência e Replay** | `POST /api/v1/admin/events/replay` (Aircraft e Auth) + pedido modelo para demonstração manual de `202 Accepted` com instância dona parada |

## Execução repetível e consistência eventual

- **Identificadores únicos por execução:** o primeiro pedido gera automaticamente `runId`, `testUsername`, `testModel`,
  `testReg` (ex.: `CS-E4K2`) e `testIata` (ex.: `ZKP`), permitindo correr a coleção várias vezes seguidas sem conflitos
  `409` com dados de execuções anteriores.
- ***Polling* assíncrono:** como as leituras em MongoDB e as cópias locais são atualizadas de forma assíncrona via
  RabbitMQ, os pedidos de verificação repetem automaticamente até `pollMaxAttempts` vezes (por omissão 25 × 400 ms = 10 s)
  usando `postman.setNextRequest(...)` antes de avaliarem as asserções.

## Como correr

### 1. Arrancar o sistema completo
```powershell
.\scripts\deploy.ps1 -WithObservability
```
Aguarda que o `deploy.ps1` termine o *replay* inicial das instâncias.

### 2. No Postman (UI)
1. Importa `postman/AISafe-A2.postman_collection.json` e `postman/AISafe-A2.postman_environment.json`.
2. Seleciona o ambiente **AISafe A2 — Local (14 instâncias)** no canto superior direito.
3. Abre **Runner** na coleção **AISafe A2 — End-to-End Integration Suite**, deixa as pastas `01` a `08` selecionadas
   (desmarca apenas o pedido manual `[Manual] 202 Accepted com dona parada` se ambas as instâncias estiverem ativas) e
   clica em **Run**.

### 3. Na linha de comandos (Newman)
```powershell
npx newman run postman/AISafe-A2.postman_collection.json `
  -e postman/AISafe-A2.postman_environment.json `
  --folder "01. Saúde e Observabilidade" `
  --folder "02. Auth — Login e Replicação AMQP (LWW)" `
  --folder "03. Aircraft — CQRS e Encaminhamento à Dona" `
  --folder "04. Airports — CQRS e Cópia Local de Modelos" `
  --folder "05. Routes — CQRS, ID Determinístico e Projeções Cruzadas" `
  --folder "06. Flight Ops — CQRS em Processos Separados" `
  --folder "07. Maintenance — Event Sourcing e Saga por Coreografia" `
  --folder "08. Resiliência e Replay"
```

## Cenário manual de `202 Accepted` (dona parada)
Para demonstrar o comportamento de tolerância a falhas com a instância dona parada (ver também
[`../docs/Tolerancia-a-Falhas.md`](../docs/Tolerancia-a-Falhas.md)):
1. Fecha a janela de `aircraft-r2` (porta `8022`).
2. Envia o pedido **`[Manual] Criar aeronave com dona parada (202 Accepted)`** na pasta `08` (usa uma matrícula cuja
   dona é `aircraft-r2`, enviada para `aircraft-r1`).
3. Confirma resposta `202 Accepted` com cabeçalho `Location: /api/v1/commands/{id}` e `GET /api/v1/commands/{id}` em
   `PENDING`.
4. Volta a arrancar `aircraft-r2` (`.\scripts\run.ps1 -Service aircraft -Replica 2 -NoBuild`) e repete
   `GET /api/v1/commands/{id}` → `DONE` (`201`).
