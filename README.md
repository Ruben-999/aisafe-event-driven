# AISafe — Assignment 2 (Sistemas Distribuídos, LETI/ISEP 2026/27)

Evolução do sistema distribuído **AISafe Flight Management System** (do Assignment 1 síncrono) para uma arquitetura
**assíncrona e orientada a eventos** com **CQRS**, **AMQP (cluster RabbitMQ)**, **Database-per-Instance** (PostgreSQL +
MongoDB + Redis), **Event Sourcing**, **Saga por coreografia**, **Pact**, **Postman E2E** e **Observabilidade**
(OpenTelemetry/Jaeger + Prometheus + Grafana).

---

## Arquitetura em resumo

- **6 microserviços Spring Boot 4 / Java 21**, cada um com **≥ 2 instâncias** (14 processos JVM no total):
  - `auth-service` (`8011`, `8012`) — utilizadores, login e JWT; replicação assíncrona via `auth.user.changed` (Outbox/Inbox + *Last-Writer-Wins*).
  - `aircraft-service` (`8021`, `8022`) — modelos e aeronaves (CQRS + participante da Saga de manutenção + projeções de rotas/voos para US203/US204/US206).
  - `airports-service` (`8031`, `8032`) — aeroportos, pistas e certificações (CQRS + cópia local de modelos + projeção de rotas para US210).
  - `routes-service` (`8041`, `8042`) — rotas e rede (CQRS + ID determinístico `UUID("route:ORIG-DEST")` + cópia local de aeroportos + projeção de voos para US214).
  - `maintenance-service` (`8051`, `8052`) — templates e registos com **Event Sourcing** (event store, snapshots, `/history`, `?at=`), **Saga por coreografia** com o Aircraft e alertas US222 em cache Redis.
  - `flight-operations-service` — **CQRS em processos separados**:
    - Escrita: `flightops-cmd-r1/r2` (`8061`, `8062`) — só PostgreSQL (com cópias locais de Aircraft, Airports e Routes).
    - Leitura: `flightops-qry-r1/r2` (`8063`, `8064`) — só MongoDB + Redis.
- **Biblioteca partilhada de infraestrutura** (`aisafe-messaging`): apenas infraestrutura (zero domínio) — `EventEnvelope`, Transactional Outbox + `OutboxRelay` (*publisher confirms*), `Inbox` idempotente, `CommandGateway`/`CommandDispatcher` (*request-reply* com timeout → `202 Accepted`), retry por TTL + DLQ (*parking lot*), replay da outbox, propagação W3C `traceparent` e métricas Micrometer.
- **Comunicação:** externa em **HTTP REST** (`/api/v1/...`, OpenAPI/Swagger UI); entre serviços **exclusivamente AMQP** sobre um **cluster RabbitMQ de 3 nós** com *quorum queues* (Raft).
- **Database-per-Instance:** cada instância de cada serviço tem as suas próprias bases de dados em contentores dedicados (`pg-<svc>-rN`, `mongo-<svc>-rN`, `redis-<svc>-rN`).

---

## Pré-requisitos

- **JDK 21+** (ex.: OpenJDK 21 ou 23; o `scripts/run.ps1` deteta automaticamente `JAVA_HOME`, `Eclipse Adoptium`, `Program Files\Java` e `%USERPROFILE%\.jdks`).
- **Docker Desktop** (ou Docker Engine com `docker compose` v2) em execução.
- **Postman** (ou Node.js / `npx newman`) para executar a suite de testes de integração E2E.

---

## Instruções de Deployment (passo a passo)

### 1. Configurar variáveis de ambiente da infraestrutura (uma vez)
```powershell
Copy-Item infra/.env.example infra/.env
```
> O ficheiro `infra/.env` não é versionado em Git; os valores de `.env.example` funcionam imediatamente para desenvolvimento e demonstração local.

### 2. Arrancar o sistema completo (infraestrutura + observabilidade + 14 instâncias)
```powershell
.\scripts\deploy.ps1 -WithObservability
```
O script `deploy.ps1`:
1. Arranca no Docker Compose (projeto `aisafe-a2`, contentores `a2-*`) o cluster RabbitMQ de 3 nós, todas as bases de dados dedicadas por instância (12 PostgreSQL, 10 MongoDB, 10 Redis) e o stack de observabilidade (Jaeger, Prometheus e Grafana).
2. Compila todos os módulos com `.\mvnw.cmd package -DskipTests`.
3. Arranca as 14 instâncias JVM (uma janela por instância), aguarda `/actuator/health` ficar `UP` e executa automaticamente `POST /api/v1/admin/events/replay` para sincronizar todos os *seeds* e projeções iniciais.

#### Opções úteis de deployment
```powershell
# Arrancar apenas um subconjunto de serviços (poupa RAM)
.\scripts\deploy.ps1 -Services auth,aircraft,maintenance

# Arrancar uma instância isolada (PowerShell / Bash)
.\scripts\run.ps1 -Service aircraft -Replica 1 -NoBuild
.\scripts\run.ps1 -Service flightops -Replica 1 -Role command -NoBuild
.\scripts\run.ps1 -Service flightops -Replica 1 -Role query -NoBuild
./scripts/run.sh aircraft 1

# Parar todas as instâncias JVM e contentores Docker
.\scripts\deploy.ps1 -Stop
```

---

## Mapa de Portas e Interfaces

| Serviço / Ferramenta | Instâncias HTTP | PostgreSQL | MongoDB | Redis | Swagger UI |
|---|---|---|---|---|---|
| **Auth** | `8011` (`r1`), `8012` (`r2`) | `5411`, `5412` | — | — | `http://localhost:8011/swagger-ui.html` |
| **Aircraft** | `8021` (`r1`), `8022` (`r2`) | `5421`, `5422` | `27021`, `27022` | `6321`, `6322` | `http://localhost:8021/swagger-ui.html` |
| **Airports** | `8031` (`r1`), `8032` (`r2`) | `5431`, `5432` | `27031`, `27032` | `6331`, `6332` | `http://localhost:8031/swagger-ui.html` |
| **Routes** | `8041` (`r1`), `8042` (`r2`) | `5441`, `5442` | `27041`, `27042` | `6341`, `6342` | `http://localhost:8041/swagger-ui.html` |
| **Maintenance** | `8051` (`r1`), `8052` (`r2`) | `5451`, `5452` | `27051`, `27052` | `6351`, `6352` | `http://localhost:8051/swagger-ui.html` |
| **Flight Ops (`cmd`)** | `8061` (`r1`), `8062` (`r2`) | `5461`, `5462` | — | — | `http://localhost:8061/swagger-ui.html` |
| **Flight Ops (`qry`)** | `8063` (`r1`), `8064` (`r2`) | — | `27061`, `27062` | `6361`, `6362` | `http://localhost:8063/swagger-ui.html` |

### Consolas de Infraestrutura e Observabilidade
- **RabbitMQ Management UI:** `http://localhost:15672` (`aisafe` / `aisafe-dev`; nós 2 e 3 em `15673`, `15674`)
- **Grafana (dashboard pré-provisionado *AISafe A2*):** `http://localhost:3000` (acesso anónimo Admin)
- **Jaeger (tracing distribuído OpenTelemetry):** `http://localhost:16686`
- **Prometheus (métricas `/actuator/prometheus` + RabbitMQ):** `http://localhost:9090`

---

## Testes

### 1. Build e testes automatizados (unitários + Pact + Testcontainers)
Com o **Docker Desktop** a correr (necessário para os testes de integração com Testcontainers):
```powershell
.\mvnw.cmd verify
```
Apenas testes unitários e de contrato **Pact** (sem Docker):
```powershell
.\mvnw.cmd test '-Dtest=!*IntegrationTest' '-Dsurefire.failIfNoSpecifiedTests=false'
.\mvnw.cmd -pl auth-service -am test '-Dtest=AuthApiIntegrationTest'
```

### 2. Testes de integração ponta-a-ponta (Postman / Newman)
Com o sistema a correr (`.\scripts\deploy.ps1 -WithObservability`):
- **Postman UI:** importar [`postman/AISafe-A2.postman_collection.json`](postman/AISafe-A2.postman_collection.json) e
  [`postman/AISafe-A2.postman_environment.json`](postman/AISafe-A2.postman_environment.json) e executar no **Collection Runner**.
- **CLI (Newman):** ver comandos completos em [`postman/README.md`](postman/README.md).

---

## Documentação

| Documento | Conteúdo |
|---|---|
| [`docs/SISDIS-2026-2027-P2.pdf`](docs/SISDIS-2026-2027-P2.pdf) | Enunciado oficial do Assignment 2 |
| [`docs/Desenho-Arquitetura.md`](docs/Desenho-Arquitetura.md) | Arquitetura global, requisitos → implementação, tecnologias e divisão do trabalho |
| [`docs/Decisoes-e-Alternativas.md`](docs/Decisoes-e-Alternativas.md) | Modelo de consistência (CAP), padrões de comunicação e discussão de alternativas |
| [`docs/Tolerancia-a-Falhas.md`](docs/Tolerancia-a-Falhas.md) | Guião passo-a-passo dos 11 cenários de tolerância a falhas |
| [`docs/Eventos.md`](docs/Eventos.md) | Catálogo completo de eventos, comandos e envelopes AMQP |
| [`docs/arquitetura/README.md`](docs/arquitetura/README.md) | Diagramas **C4 (L1–L3)** e **4+1** (PlantUML) |
| [`contracts/pacts/README.md`](contracts/pacts/README.md) | Contratos de eventos Pact (consumidores e produtores) |
| [`postman/README.md`](postman/README.md) | Guia da coleção Postman E2E |
| [`CONTRIBUTING.md`](CONTRIBUTING.md) | Regras de Git, branches e Conventional Commits |
| READMEs por módulo | [`aisafe-messaging`](aisafe-messaging/README.md) · [`auth`](auth-service/README.md) · [`aircraft`](aircraft-service/README.md) · [`airports`](airports-service/README.md) · [`routes`](routes-service/README.md) · [`maintenance`](maintenance-service/README.md) · [`flight-operations`](flight-operations-service/README.md) |
