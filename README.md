# AISafe — Event-Driven Microservices

The **AISafe Flight Management System** rebuilt on an **asynchronous, event-driven architecture**: 6 Spring Boot
microservices that talk to each other **only through AMQP** (a 3-node RabbitMQ cluster), with **CQRS**, **Event
Sourcing**, a **choreographed Saga**, a **transactional outbox/inbox** and full **observability**.

> Team project (3 students) for the Distributed Systems course (SIDIS) of the Telecommunications and Computer
> Engineering degree at ISEP, 2026/27. It evolves the synchronous REST version,
> **[aisafe-sync-microservices](https://github.com/Ruben-999/aisafe-sync-microservices)**: *"services used to ask each
> other at request time; now each service publishes what happens to it and the others keep their own view of the
> data."*
> The detailed documentation in `docs/` is in Portuguese.

## Architecture

![C4 container diagram](docs/arquitetura/C4-L2-contentores.png)

- **6 microservices, 2 instances each** (14 JVMs): Auth, Aircraft, Airports, Routes, Maintenance and Flight
  Operations. External clients use **REST** (`/api/v1/...`, OpenAPI); service-to-service communication is **AMQP only**.
- **Database per instance** — every instance has its own PostgreSQL (write model, outbox, inbox), MongoDB (read
  model) and Redis (cache for the expensive queries).
- **RabbitMQ cluster (3 nodes) with quorum queues** (Raft), so the broker is not a single point of failure.

## Patterns implemented

- **CQRS** — writes go to PostgreSQL, reads are served from denormalized MongoDB projections that are updated **only
  through events**. The read/write split is a deployment decision: Flight Operations runs command and query sides as
  **separate processes** (`AISAFE_ROLE=command|query`), the other services run both in one process.
- **Single-writer partitioning** — each aggregate has an owner instance (hash of its key); commands are routed to the
  owner through the broker (**request-reply** with timeout → `202 Accepted` + command status endpoint), so accepted
  writes are never lost when the owner is down.
- **Transactional Outbox + idempotent Inbox** — events are stored in the same transaction as the state change and
  published with publisher confirms; consumers deduplicate by `eventId` → effectively-once processing.
  `aggregateVersion` keeps projections from regressing on out-of-order events.
- **Event Sourcing** for maintenance records — append-only event store with optimistic concurrency, snapshots,
  full history and point-in-time queries (`?at=`).
- **Choreographed Saga** between Maintenance and Aircraft, with timeouts and compensating events.
- **Retry with delay and dead-letter queues** (parking lot) so a poison message never blocks a queue.
- **Local reference copies** built from events replace the synchronous calls between services of the first version.
- **`/api/v2/unicorns`** — a read-only projection fed by events from three bounded contexts (example of API evolution
  without breaking `v1`).

## Observability and testing

- **Distributed tracing** with OpenTelemetry → **Jaeger**; the W3C `traceparent` travels in AMQP headers, so one
  request can be followed across the broker and several services.
- **Metrics** with Micrometer → **Prometheus** → **Grafana** (provisioned dashboard: queue depth, DLQ, projection lag,
  latency and errors per service).
- **Testing** — ~180 unit and integration tests with **Testcontainers** (real RabbitMQ, PostgreSQL, MongoDB, Redis),
  **Pact** message contracts between producers and consumers, and an end-to-end **Postman** collection.

## Tech stack

Java 21 · Spring Boot 4 · RabbitMQ (AMQP 0-9-1) · PostgreSQL · MongoDB · Redis · OpenTelemetry · Jaeger · Prometheus ·
Grafana · Testcontainers · Pact · Docker Compose · Postman

## Running locally

Requirements: JDK 21, Docker Desktop (the full system needs a fair amount of RAM).

```powershell
Copy-Item infra/.env.example infra/.env        # local configuration (not versioned)
.\scripts\deploy.ps1 -WithObservability        # broker, databases, observability and the 14 instances
.\scripts\deploy.ps1 -Services auth,aircraft,maintenance   # or just a subset
.\scripts\deploy.ps1 -Stop
```

| Console | URL |
|---|---|
| Swagger UI (e.g. Aircraft r1) | http://localhost:8021/swagger-ui.html |
| RabbitMQ management | http://localhost:15672 |
| Grafana | http://localhost:3000 |
| Jaeger | http://localhost:16686 |

Tests: `.\mvnw.cmd verify` (Docker required for Testcontainers). Postman: [`postman/README.md`](postman/README.md).

## Documentation

| Document | Contents |
|---|---|
| [`docs/Desenho-Arquitetura.md`](docs/Desenho-Arquitetura.md) | Architecture design and the reasoning behind each technology |
| [`docs/Decisoes-e-Alternativas.md`](docs/Decisoes-e-Alternativas.md) | Consistency model (CAP), communication patterns and alternatives considered |
| [`docs/Eventos.md`](docs/Eventos.md) | Event and command catalogue, message envelope |
| [`docs/Tolerancia-a-Falhas.md`](docs/Tolerancia-a-Falhas.md) | Step-by-step fault-tolerance scenarios |
| [`docs/arquitetura/`](docs/arquitetura/README.md) | C4 (L1–L3) and 4+1 diagrams (PlantUML) |

## Roadmap

Being extended into a production-ready deployment: **Kubernetes**, **Keycloak** (OAuth2/OIDC), resilience patterns
with **Resilience4j** and **canary releases**.
