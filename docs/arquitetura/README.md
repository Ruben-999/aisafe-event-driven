# Arquitetura — Diagramas C4 e 4+1 (AISafe A2)

Diagramas em PlantUML (autónomos, sem dependências externas), com a imagem `.png` já gerada ao lado de cada fonte, que documentam a arquitetura assíncrona do Assignment 2
nos níveis C4 (L1–L3) e nas vistas 4+1 (Lógica, Processos, Implementação e Física).

| Vista / Nível | Ficheiro | O que mostra |
|---|---|---|
| **C4 Nível 1 — Contexto** | [`C4-L1-contexto.png`](C4-L1-contexto.png) ([fonte](C4-L1-contexto.puml)) | Atores (Admin, Backoffice, ATCC, Supervisor, Técnico) e o sistema AISafe A2 |
| **C4 Nível 2 — Contentores** | [`C4-L2-contentores.png`](C4-L2-contentores.png) ([fonte](C4-L2-contentores.puml)) | Os 6 serviços (Flight Ops separado em `cmd`/`qry`), BDs dedicadas por instância (PostgreSQL, MongoDB, Redis), cluster RabbitMQ (3 nós) e stack de observabilidade (Jaeger, Prometheus, Grafana) |
| **C4 Nível 3 — Componentes (CQRS)** | [`C4-L3-componentes-cqrs.png`](C4-L3-componentes-cqrs.png) ([fonte](C4-L3-componentes-cqrs.puml)) | Interior de um serviço CQRS típico (`api`, `command`, `query`, `domain`) e integração com a biblioteca `aisafe-messaging` |
| **C4 Nível 3 — Componentes (Maintenance ES)** | [`C4-L3-componentes-maintenance-es.png`](C4-L3-componentes-maintenance-es.png) ([fonte](C4-L3-componentes-maintenance-es.puml)) | Event Store append-only, snapshots, projeções temporais (`?at=`, `/history`), cache Redis (US222) e Saga por coreografia |
| **Vista Lógica — Mapa de Eventos** | [`Vista-Logica-Eventos.png`](Vista-Logica-Eventos.png) ([fonte](Vista-Logica-Eventos.puml)) | Bounded contexts e ligações pub/sub via `aisafe.events` (quem produz e quem consome cada evento) |
| **Vista de Processos — Comandos CQRS e 202** | [`Vista-Processos-CQRS-Comandos.png`](Vista-Processos-CQRS-Comandos.png) ([fonte](Vista-Processos-CQRS-Comandos.puml)) | Encaminhamento por hash à dona, resposta síncrona vs `202 Accepted` com dona em baixo, outbox relay e projeção MongoDB |
| **Vista de Processos — Fluxo de Voo e Tracing** | [`Vista-Processos-Fluxo-Voo-Tracing.png`](Vista-Processos-Fluxo-Voo-Tracing.png) ([fonte](Vista-Processos-Fluxo-Voo-Tracing.puml)) | `POST /api/v1/scheduled-flights` ponta-a-ponta (Flight Ops `cmd` → `qry` + projeções Aircraft/Routes/Maintenance) com propagação W3C `traceparent` para o Jaeger |
| **Vista de Processos — Auth LWW** | [`Vista-Processos-Auth-LWW.png`](Vista-Processos-Auth-LWW.png) ([fonte](Vista-Processos-Auth-LWW.puml)) | Replicação assíncrona `auth.user.changed` entre `auth-r1` e `auth-r2` com Outbox, Inbox e *Last-Writer-Wins* |
| **Vista Física — Implantação** | [`Vista-Fisica-Implantacao.png`](Vista-Fisica-Implantacao.png) ([fonte](Vista-Fisica-Implantacao.puml)) | Topologia de execução (14 JVMs no host + 35 contentores Docker Compose com isolamento total Database-per-Instance) |

> **Diagrama da Saga de Manutenção:** mantido no módulo respetivo em
> [`../../maintenance-service/docs/SD-saga-manutencao-eventos.png`](../../maintenance-service/docs/SD-saga-manutencao-eventos.png) ([fonte](../../maintenance-service/docs/SD-saga-manutencao-eventos.puml)).

## Como visualizar
- **Imagens:** cada diagrama tem o `.png` correspondente nesta pasta (e nas pastas `docs/` de cada serviço).
- **Editar a fonte:** plugin *PlantUML Integration* (IntelliJ IDEA / VS Code) sobre o `.puml`.
- **Regenerar:** `java -jar plantuml.jar -charset UTF-8 -tpng docs/arquitetura/*.puml`.
