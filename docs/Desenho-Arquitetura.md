# AISafe A2 — Desenho da arquitetura

> Documento de referência do grupo para o Assignment 2. Diz **o que** vamos construir e **porquê**.
> Os detalhes de implementação ficam para quem implementa, dentro destas regras.
> Decisões marcadas com **(proposta)** foram sugeridas na fase de desenho e podem ser revistas pelo grupo — se
> mudarem, atualizar aqui.

---

## 1. Intenção

No A1 partimos o monólito AISafe em 6 serviços que comunicam **de forma síncrona** (REST entre serviços,
reencaminhamento entre réplicas, anti-entropia, Saga por chamadas HTTP, mTLS). O A2 é a **mesma aplicação
reescrita sobre uma arquitetura assíncrona, orientada a eventos**.

O projeto tem dois objetivos, por esta ordem:
1. Cumprir o enunciado com profundidade e saber defender cada decisão (defesa **individual**).
2. Ser um projeto forte para o CV: mostrar domínio de arquiteturas síncronas (A1) **e** assíncronas (A2), com
   tecnologias e padrões usados no mercado.

A história que o projeto conta: *"No A1 os serviços perguntavam uns aos outros na hora; no A2 cada serviço
publica o que lhe acontece e os outros mantêm a sua própria vista dos dados."*

### Não-objetivos
- Kubernetes, service mesh, API gateway, gRPC, GraphQL, Kafka → **nível 3**, só se sobrar tempo (§12).
- Interface gráfica.

### Anti-objetivos (falha mesmo que "funcione")
- Tecnologias metidas sem resolver um problema concreto do sistema — cada uma tem de ter justificação em §11.
- Chamadas síncronas escondidas entre serviços (REST serviço→serviço). Entre serviços é **só AMQP**.
- Um ponto único de falha no caminho dos pedidos (broker, BD ou serviço não replicado).
- Algum elemento do grupo não conseguir explicar uma parte do sistema na defesa.

---

## 2. Requisitos do enunciado → onde são cumpridos

| Requisito (enunciado) | Como | Secção |
|---|---|---|
| CQRS nos recursos de domínio (aircraft/maintenance, airports/routes, flight ops) | Lado de escrita (PostgreSQL) e de leitura (MongoDB) separados em cada serviço; leitura atualizada só por eventos | §5 |
| AMQP + message broker entre serviços | RabbitMQ (cluster de 3 nós), eventos e comandos | §6 |
| Endpoints externos continuam HTTP REST | `/api/v1/...` (+ `/api/v2/unicorns`), OpenAPI | §8 |
| Database-per-Service (BD dedicada por **instância**) | Cada instância tem o seu PostgreSQL e MongoDB (e o seu Redis, para dados temporários) | §4 |
| ≥ 2 instâncias de cada serviço | 2 instâncias (r1, r2) de cada um dos 6 serviços | §4 |
| Testes de integração Postman, incluindo `/api/v2/unicorns` | Coleção Postman + mock server; unicorns é uma projeção do lado de leitura | §8, §10 |
| Documentar decisões, modelo de consistência, padrões de comunicação, tolerância a falhas | Este documento + `docs/` + C4/C4+1 | §7, §9 |

---

## 3. Base: o que se aproveita do A1

**Decisão (proposta): partir do código do A1, não do monólito.** O A1 já tem o domínio dividido em bounded
contexts (DDD), as validações das regras de negócio, os DTOs, a segurança JWT, o OpenAPI (springdoc) e cerca de
280 testes. O que muda é a **camada de comunicação e de dados**, não o domínio.

| Do A1 | No A2 |
|---|---|
| `domain/` (agregados, value objects, invariantes) | **Mantém-se** (ajustes pontuais) |
| `api/` (controladores REST, DTOs) | Mantém-se, mas separado em controladores de **comando** e de **consulta** |
| `application/` (casos de uso) | Dividido em *command handlers* e *query handlers* |
| `infrastructure/remote` (clientes REST de outros serviços) | **Removido** → consumidores de eventos + cópias locais (§6.4) |
| `infrastructure/peers` (fan-out, reencaminhamento, anti-entropia) | **Removido** → leituras locais; comandos encaminhados por AMQP (§5.3) |
| Saga por HTTP (Maintenance ↔ Aircraft) | Saga por **coreografia** com eventos (§6.6) |
| mTLS entre serviços (REST) | Opcional: TLS com certificado de cliente no AMQP, reaproveitando a CA do A1 (§12) |
| JWT (HS256, validado localmente) | **Mantém-se** |
| Esquema de portas `80Nx` / `54Nx` | Mantém-se e estende-se (§4.2) |

O monólito PSOFT continua a ser referência só de leitura no repositório do A1 (`psoft-monolith/`).

---

## 4. Visão geral

### 4.1 Serviços

| # (N) | Serviço | Bounded context | CQRS | Event Sourcing |
|---|---|---|---|---|
| 1 | `auth-service` | Utilizadores, login, JWT | Não (não é recurso de domínio do enunciado) | Não |
| 2 | `aircraft-service` | Modelos e aeronaves; **`/api/v2/unicorns`** | Sim | Não |
| 3 | `airports-service` | Aeroportos, pistas, certificações | Sim | Não |
| 4 | `routes-service` | Rotas | Sim | Não |
| 5 | `maintenance-service` | Templates e registos de manutenção | Sim | **Sim** (registos de manutenção) |
| 6 | `flight-operations-service` | Voos agendados | Sim | Não |

> A numeração N é a do A1 (confirmada no `infra/docker-compose.yml` do A1: `pg-auth` 541x … `pg-flightops` 546x).

### 4.2 Implantação (Docker Compose)

Por **instância** `x ∈ {1,2}` de cada serviço `N`:

| Contentor | Papel | Porta (proposta) |
|---|---|---|
| `<svc>-r<x>` | Aplicação Spring Boot | `80Nx` |
| `pg-<svc>-r<x>` | PostgreSQL — modelo de **escrita**, outbox, inbox, cópias de referência | `54Nx` |
| `mongo-<svc>-r<x>` | MongoDB — modelo de **leitura** (projeções) | `270Nx` |
| `redis-<svc>-r<x>` | Redis — estado dos comandos (com TTL) e cache das vistas que dependem da hora atual (§5.4) | `63Nx` |

Partilhado:

| Contentor | Papel |
|---|---|
| `rabbitmq-1/2/3` | Cluster RabbitMQ de 3 nós (quorum queues), UI de gestão em `15672` |
| `jaeger` | Traces (OpenTelemetry) |
| `prometheus`, `grafana` | Métricas e dashboards |

O Auth não tem MongoDB nem Redis (não tem CQRS).

O Compose tem nome de projeto próprio (`aisafe-a2`) e contentores com prefixo `a2-`, para não reutilizar os do A1
(ambos estão numa pasta `infra`). As portas dos PostgreSQL são as do A1: não correr os dois projetos ao mesmo tempo.

**Perfis do Compose** (para caber num portátil): `infra` (RabbitMQ), `core` (serviços + BDs), `obs`
(Jaeger/Prometheus/Grafana), e perfis por serviço para arrancar só um subconjunto. A observabilidade **não está no
caminho dos pedidos**: se cair, o sistema continua a funcionar (não é um SPOF).

### 4.3 Diagrama (C4 nível 2, simplificado)

```
                Cliente (Postman)
                       │ HTTPS/REST  /api/v1/…  /api/v2/unicorns
     ┌─────────────────┼───────────────────────────────────────────┐
     ▼                 ▼                                           ▼
 aircraft-r1/r2   airports-r1/r2   routes-r1/r2   maintenance-r1/r2   flightops-r1/r2   auth-r1/r2
  │  │   │          (cada instância: PostgreSQL escrita · MongoDB leitura · Redis temporário)
  │  │   │
  └──┴───┴──── AMQP ────►  ┌──────────────────────────────────┐
                           │ RabbitMQ cluster (3 nós, quorum) │
                           │  aisafe.events   (topic)         │
                           │  aisafe.commands (direct)        │
                           │  aisafe.retry / aisafe.dlx       │
                           └──────────────────────────────────┘
        traces ──► Jaeger        métricas ──► Prometheus ──► Grafana
```

Os diagramas oficiais (C4 L1–L3, C4+1, sequências) ficam em `docs/arquitetura/` em PlantUML, como no A1.

---

## 5. CQRS

### 5.1 Regra fundamental
**O lado de leitura só aprende pelo broker.** Mesmo os eventos do próprio serviço chegam à projeção através do
RabbitMQ, nunca por chamada interna. Consequências:
- Escrita e leitura podem correr no mesmo processo **ou** em processos separados sem mudar código (§5.2).
- Qualquer instância pode responder a qualquer leitura: todas recebem todos os eventos e montam a vista completa.
  Acaba o *fan-out* de leituras do A1.

### 5.2 Mesmo processo ou processos separados — decisão
Separar escrita e leitura em aplicações independentes dá 6 × 2 × 2 = 24 JVMs só para os serviços de domínio, o que
num portátil pesa muito e não acrescenta nada de novo à demonstração.

**Decisão (proposta):** uma aplicação por serviço, com **papel configurável**:
`AISAFE_ROLE=command | query | all` (por omissão `all`). Dentro da aplicação, os pacotes `command/` e `query/` são
independentes: cada lado tem a sua BD e nenhum chama o outro.

- **Todos os serviços de domínio têm CQRS completo no código**, e qualquer um pode correr separado só com
  configuração.
- **Na implantação normal**, o **Flight Ops corre sempre separado** (`flightops-cmd-r1/r2` +
  `flightops-qry-r1/r2`). Não é só para a demonstração: é o serviço com mais leituras (pesquisa de voos,
  estatísticas, e é a origem dos eventos que alimentam projeções noutros serviços), por isso é onde a escala
  independente faz sentido. Os restantes correm em `all`, porque separá-los duplicava as JVMs sem ganho real.

O argumento para a defesa: *"a separação é uma decisão de implantação, não de código"*.

**Verificado (2026-11-17):** `flightops-cmd-r1/r2` (só PostgreSQL) + `flightops-qry-r1/r2` (só MongoDB + Redis). Um voo
pedido à cmd-r2 é executado pela dona cmd-r1 e lido nas duas qry; com a cmd-r1 parada, o pedido dá 202 e as leituras
continuam nas qry; quando a cmd-r1 volta o comando é aplicado e o estado `DONE` aparece nas qry. As instâncias `cmd`
encontram a dona de um voo existente por um índice local voo → matrícula (não têm lado de leitura).

### 5.3 Lado de escrita: quem é dono de cada agregado
Cada instância tem a sua BD de escrita, por isso **cada agregado tem uma instância dona** (como no A1).

- **Dona = `hash(chave de partição) mod 2`** (proposta), com chave de partição escolhida por serviço:

| Serviço | Agregado | Chave de partição | Porquê |
|---|---|---|---|
| Aircraft | `Aircraft` | matrícula | A unicidade da matrícula é verificada localmente na dona |
| Aircraft | `AircraftModel` | nome do modelo | Idem |
| Airports | `Airport` | código IATA | Idem |
| Routes | `FlightRoute` | id da rota = **UUID determinístico do par** origem-destino | O par é único → verificado na dona; o mesmo id em qualquer instância (ver `docs/Eventos.md`) |
| Maintenance | `MaintenanceRecord` | matrícula da aeronave | Registos da mesma aeronave na mesma dona |
| Maintenance | `MaintenanceTemplate` | nome do modelo | — |
| Flight Ops | `ScheduledFlight` | **matrícula da aeronave** | A sobreposição de voos da mesma aeronave passa a ser uma verificação **local** (no A1 exigia consultar todos os shards) |

- O número de instâncias por serviço é **fixo e configurado** (2). A função de hash tem de ser a mesma em todas as
  instâncias (proposta: `Math.floorMod(chave.hashCode(), 2) + 1`). Mudar o número de instâncias obriga a
  redistribuir (fora do âmbito).
- **Fluxo de um comando:** o cliente envia `POST/PUT/PATCH` para **qualquer** instância → esta calcula a dona e
  publica o comando em `aisafe.commands` com a routing key `<svc>.<dona>` → a dona processa e responde (padrão
  *request-reply* do RabbitMQ: `reply_to` + `correlation_id`, tutorial 6 do Lab 7).
  **Mesmo quando quem recebe é a dona, o comando passa pela fila**: assim há um único ponto de serialização por
  agregado, e os comandos em espera não são ultrapassados.
- **Pedidos que só trazem um id** (ex. `PATCH /maintenance-records/{id}`): a instância que recebe obtém a chave de
  partição (a matrícula) da sua projeção de leitura, que tem todos os agregados; se ainda não o tiver → 404.
- Catálogo completo de comandos e eventos: **`docs/Eventos.md`**; exemplos de cada evento em `contracts/examples/`.
- **Estado do comando:** a dona publica `<svc>.command.completed` / `<svc>.command.rejected` (com o `commandId`) em
  `aisafe.events`; o lado de leitura de **todas** as instâncias guarda esse estado **no seu Redis, com TTL**
  (proposta: 15 min), por isso `GET .../commands/{commandId}` funciona em qualquer instância. Passado o TTL, o
  estado desaparece sozinho (`404`): é informação temporária que não deve acumular-se no Mongo.
- **Resposta HTTP:** a instância que recebeu espera pela resposta até um prazo curto (proposta: 2 s).
  - Responde a tempo → `201`/`200`/`4xx` normal.
  - Não responde (dona em baixo ou lenta) → `202 Accepted` com `Location` para o estado do comando
    (`GET /api/v1/<recurso>/commands/{commandId}`). O comando **fica na fila durável** e é processado quando a dona
    voltar. **Nenhuma escrita aceite se perde.**
- Na dona: validar invariantes → gravar o agregado **e** o evento na tabela `outbox` **na mesma transação** (§6.3).

### 5.4 Lado de leitura
- **Projeções em MongoDB**, uma coleção por vista, já desnormalizadas para a consulta (sem *joins*).
- Atualizadas por consumidores de eventos (próprios e de outros serviços).
- **Redis só onde tem justificação forte** (não é uma cache genérica por cima do Mongo: as projeções já são vistas
  preparadas para a consulta, e uma cache aí quase não ganharia nada):
  1. **Estado dos comandos** (§5.3): dados chave→valor temporários com TTL.
  2. **Vistas que dependem da hora atual**, que não podem ser só uma projeção porque o resultado muda com o
     tempo mesmo sem chegar nenhum evento. Exemplos: `/api/v2/unicorns` ("manutenção em atraso") e os alertas de
     manutenção (US222, que no A1 já eram calculados no pedido). São calculadas na leitura a partir das projeções
     do Mongo e guardadas no Redis com **TTL curto** (proposta: 30 s), **mais invalidação por evento** (o projetor
     apaga a entrada quando chega um evento que a altera).
  - As estatísticas (por aeronave, rota, aeroporto) são projeções puras, por isso **não** têm cache.
- O Redis existe nas instâncias que fazem leitura (modo `query` ou `all`) dos serviços de domínio. Se o Redis
  cair, nada se perde: o estado dos comandos volta a ser `404` e as vistas calculam-se sem cache.
- Respostas de leitura levam um cabeçalho com a posição da projeção (proposta: `X-Projection-Version`), para se ver
  na demonstração que a leitura pode estar ligeiramente atrasada.

### 5.5 Reconstrução de projeções
Uma instância nova, ou com o MongoDB apagado, tem de conseguir reconstruir a vista:
- **Maintenance:** repete o *event store* (§6.5).
- **Restantes (implementado):** a tabela `outbox` não é apagada depois de publicada e funciona como **registo de
  eventos** da dona. `POST /api/v1/admin/events/replay` (papel ADMIN, em qualquer instância de escrita) volta a
  publicar todos os eventos dessa instância; os consumidores são idempotentes, por isso repetir é seguro. É também o que
  resolve uma instância que **começou a ouvir depois** de os eventos terem sido publicados (ex. o Maintenance arranca
  depois do Aircraft: a sua fila ainda não existia quando as aeronaves foram semeadas). O `scripts/deploy.ps1` faz o
  replay de todas as instâncias de escrita depois de as arrancar.

---

## 6. Mensagens (RabbitMQ / AMQP)

### 6.1 Topologia

| Exchange | Tipo | Uso | Routing key |
|---|---|---|---|
| `aisafe.events` | topic | Eventos de domínio (pub/sub) | `<contexto>.<agregado>.<evento>` → ex. `aircraft.aircraft.status-changed` |
| `aisafe.commands` | direct | Comandos para a instância dona | `<svc>.<dona>` → ex. `flightops.1` |
| `aisafe.retry` | direct | Repetição com atraso | — |
| `aisafe.dlx` | direct | Mensagens que esgotaram as tentativas | — |

| Fila | Tipo | Quem consome | Porquê |
|---|---|---|---|
| `<instância>.events` | quorum, durável | só essa instância | **Cada** instância precisa de **todos** os eventos que lhe interessam para montar as suas vistas → pub/sub, uma fila por instância |
| `<serviço>.commands.<n>` | quorum, durável | a dona n | Comandos para os agregados da dona n. **Declarada por todas as instâncias** do serviço: um comando para uma dona que está em baixo (ou que nunca arrancou) fica na fila até ela voltar |
| `<instância>.events.retry` | quorum, TTL (5 s) | — | *Dead-letter* de volta à fila principal depois do TTL = retry com atraso |
| `<instância>.events.dlq` (*parking lot*) | quorum | inspeção manual / replay | Depois de N tentativas (proposta: 3) |

- *Publisher confirms* ativos, mensagens **persistentes**, consumidores com **ack manual** (ack só depois de a
  transação local terminar).
- Cluster de 3 nós com *quorum queues* (Raft): a queda de **um** nó não perde mensagens nem para o sistema.

### 6.2 Envelope de evento (contrato comum)

```json
{
  "eventId": "uuid",
  "eventType": "aircraft.status-changed",
  "schemaVersion": 1,
  "aggregateId": "CS-TUA",
  "aggregateVersion": 7,
  "occurredAt": "2026-11-17T10:15:30Z",
  "producer": "aircraft-r1",
  "correlationId": "uuid do pedido original",
  "causationId": "eventId/commandId que causou este",
  "payload": { }
}
```

- `traceparent` (W3C) vai nos **cabeçalhos AMQP**, para o *trace* continuar através do broker.
- **Evolução de esquemas:** só se acrescentam campos opcionais. Uma mudança incompatível obriga a novo
  `schemaVersion`, e os consumidores são *tolerant readers* (ignoram campos que não conhecem).

### 6.3 Entrega fiável: Outbox + Inbox
- **Transactional Outbox:** o agregado e o evento são gravados na mesma transação (`outbox`). Um *relay*
  (proposta: *polling* a cada ~200 ms) publica com confirms e marca como publicado. A garantia é **pelo menos uma
  vez**.
- **Inbox (consumidor idempotente):** cada consumidor grava o `eventId` numa tabela `inbox` **na mesma transação**
  em que aplica o efeito. Um duplicado é ignorado. O resultado é **efeito exatamente uma vez**.
  *(Escolhemos guardar a inbox na BD, e não no Redis, para que fique na mesma transação que o efeito.)*
- **Ordem:** cada evento leva `aggregateVersion`. A projeção ignora versões ≤ à que já tem. Se chegar uma versão
  com um salto, pode pedir repetição (retry) para esperar a anterior.

### 6.4 Cópias locais de dados de outros serviços (substituem o REST do A1)

| No A1 (REST síncrono) | No A2 (evento → cópia local) |
|---|---|
| Flight Ops → Aircraft (estado, modelo, lugares, alcance) | Flight Ops consome `aircraft.*` → tabela de referência no **lado de escrita** (para validar comandos) |
| Flight Ops → Routes, Airports | Idem com `routes.*`, `airports.*` |
| Routes → Airports (estado, coordenadas) | Routes consome `airports.*` |
| Maintenance → Aircraft (aeronave, modelo) | Maintenance consome `aircraft.*` |
| Airports → Aircraft (o modelo existe?) | Airports consome `aircraft.model.*` |
| Estatísticas `stats/by-aircraft`, `stats/by-route`, `stats/by-airport` | **Projeções** no lado de leitura de quem as expõe, alimentadas por `flightops.flight.*` |

As cópias de referência ficam no **PostgreSQL** (lado de escrita), porque servem para validar comandos. As vistas
para consulta ficam no **MongoDB**.

**Consistência:** a validação usa uma cópia que pode estar atrasada alguns milissegundos ou segundos. É uma escolha
consciente (AP, consistência eventual). A janela de risco e as compensações estão em §7.

### 6.5 Event Sourcing — Maintenance (registos)
- O `MaintenanceRecord` **não tem tabela de estado**: tem uma tabela `event_store` (append-only, com
  `aggregate_id, version` únicos → *optimistic concurrency*). O estado obtém-se repetindo os eventos (+ *snapshot*
  de N em N, proposta N = 20).
- Eventos: `MaintenanceRequested`, `MaintenanceStarted`, `MaintenanceCancelled`, `MaintenanceCompleted`,
  `ComponentCategorized` (*sealed interface* `RecordEvent`). Consultas temporais: `GET .../{id}/history` e
  `GET .../{id}?at=<instante>`.
- Ganhos a mostrar: histórico completo para auditoria (requisito real na aviação) e consultas temporais
  ("estado deste registo ontem às 15h"), com um endpoint de histórico.
- Os eventos do *event store* são os mesmos que vão para a outbox e para o broker.

### 6.6 Saga por coreografia — abrir/concluir manutenção
No A1 era uma Saga por HTTP. No A2 é só com eventos — não há orquestrador; cada serviço reage aos eventos do outro:

```
Maintenance (dona da matrícula)                 Aircraft (dona da matrícula)
 POST /maintenance-records → registo REQUESTED
   maintenance.record.requested ──────────────►  AVAILABLE ou já UNDER_MAINTENANCE → guarda um hold (recordId),
                                                  UNDER_MAINTENANCE → aircraft.aircraft.maintenance-started
                                                  senão → aircraft.aircraft.maintenance-rejected (motivo)
 maintenance-started  → ONGOING             ◄────
 maintenance-rejected → CANCELLED (motivo)  ◄────  (compensação)
 30 s em REQUESTED → CANCELLED ───────────────►  maintenance.record.cancelled → tira o hold
 PATCH complete → COMPLETED ──────────────────►  maintenance.record.completed → tira o hold
                                                  sem holds → AVAILABLE → aircraft.aircraft.released
```

- **Holds no Aircraft** (tabela `aircraft_maintenance_holds`): a aeronave só volta a AVAILABLE quando não houver
  nenhuma manutenção a segurá-la. A regra "não libertar enquanto houver outra em curso" fica local e exata, e libertar
  nunca falha — por isso a **conclusão não precisa de compensação** (o `reopened` do desenho inicial saiu).
- **Só a dona age:** todas as instâncias recebem os eventos, mas só a dona da matrícula (a mesma função de partição
  nos dois serviços) tem o registo / a aeronave. A `Inbox` garante um efeito por evento.
- **Timeout** (`aisafe.maintenance.saga-timeout`, 30 s): um pedido sem resposta é cancelado. Se o Aircraft estava em
  baixo e processar o pedido mais tarde, recebe a seguir o `cancelled` (mesma fila, por ordem) e liberta a aeronave:
  **a Saga converge**. A confirmação tardia (`maintenance-started` para um registo CANCELLED) é ignorada.
- Verificado no sistema real: aceite → ONGOING → COMPLETED (aeronave em manutenção e libertada); recusa com a aeronave
  em voo; Aircraft parado → timeout → CANCELLED → Aircraft volta → aeronave AVAILABLE.

### 6.7 Auth
Sem CQRS. A replicação de utilizadores entre r1 e r2, que no A1 era propagação REST + anti-entropia, passa a
eventos `auth.user.*` com *last-writer-wins* (`updatedAt`, desempate por instância). O JWT continua igual.

---

## 7. Modelo de consistência e CAP

| Dado / operação | Escolha | Comportamento numa partição/falha |
|---|---|---|
| Escritas num agregado | **CP por agregado** (uma só dona serializa) | Dona em baixo → `202` e comando em fila; não há escritas divergentes |
| Leituras | **AP**, consistência eventual | Qualquer instância responde com a última vista que tem |
| Validações entre serviços | Eventual (cópia local) | Pode aceitar com dados ligeiramente velhos → compensação/Saga |
| Unicidade (matrícula, IATA, par de rota) | Forte, na dona (pela chave de partição) | — |
| Sobreposição de voos da mesma aeronave | Forte, na dona (pela chave de partição) | — |
| Utilizadores (Auth) | AP + LWW | Convergem quando a ligação volta |

---

## 8. API externa e contratos

- REST com **versionamento por URI**: `/api/v1/...`. As rotas e regras do A1 mantêm-se onde fizer sentido.
- **OpenAPI** com springdoc e Swagger UI por serviço (já existia no A1).
- Comandos: `201`/`200` se concluídos dentro do prazo, `202 Accepted` + `Location` se ficarem em fila, `4xx` nas
  regras de negócio. `GET .../commands/{id}` devolve `PENDING | DONE | REJECTED`.
- **`/api/v2/unicorns`** (obrigatório) no lado de **leitura** do Aircraft:
  - Uma projeção que só existe no lado de leitura (não há modelo de escrita), alimentada por eventos de 3 contextos:
    `aircraft.*` (estado), `maintenance.*` (manutenção em atraso ou em curso) e `flightops.*` (carga de voos).
  - Devolve o "humor" de cada avião em JSON, por exemplo `{ "registration": "CS-TUA", "mood": "GRUMPY", "reasons": [...] }`.
  - É `v2` porque é uma vista nova sobre recursos que já existem: exemplo de evolução sem partir a `v1`.
  - Na Postman: **mock server** com o contrato (o pedido do enunciado) **e** o endpoint real, com testes iguais nos dois.
  - Regras do humor (implementadas): SLEEPY (INACTIVE) → GRUMPY (em manutenção ou sem manutenção concluída há 30
    dias) → EXCITED (IN_FLIGHT) → TIRED (≥ 3 voos nas próximas 24 h) → HAPPY. Calculado na leitura e guardado 30 s no
    Redis, porque depende da hora. Contrato e exemplo real em `docs/Eventos.md` e `contracts/examples/api-v2-unicorns.json`.
- **Pact** (testes de contrato), proposta:
  - *Message pacts* para os eventos: o consumidor (ex. Flight Ops) declara o que espera de `aircraft.status-changed`
    e o produtor (Aircraft) verifica.
  - Ficheiros de pacto num diretório partilhado do repositório (`contracts/pacts/`). Sem Pact Broker.
  - Mínimo: os contratos das cópias locais de §6.4.

---

## 9. Tolerância a falhas — cenários a demonstrar

| Cenário | Mecanismo | Resultado esperado |
|---|---|---|
| Um nó RabbitMQ cai | Cluster + quorum queues | Nada se perde, o sistema continua |
| Instância consumidora parada | Fila durável por instância | Mensagens acumulam e são processadas ao voltar (ver no Grafana) |
| Instância dona parada | Comando fica em `<serviço>.commands.<n>` | `202`, processado ao voltar |
| Serviço cai entre gravar e publicar | Outbox | O evento sai quando o serviço volta |
| Mensagem duplicada | Inbox | Efeito aplicado uma vez |
| Mensagem "venenosa" | Retry com atraso → DLQ | Não bloqueia a fila; fica no *parking lot* |
| MongoDB de uma instância apagado | Reconstrução (§5.5) | A vista volta a ficar completa |
| Saga sem resposta / rejeitada | Timeout + compensação | Registo cancelado, aeronave consistente |
| Eventos fora de ordem | `aggregateVersion` | A projeção não regride |

Cada cenário fica documentado (`docs/Tolerancia-a-Falhas.md`, como no A1) com os passos para o reproduzir.

---

## 10. Observabilidade e testes

- **Traces:** OpenTelemetry (Micrometer Tracing / OTel no Spring Boot), exportados para o **Jaeger**. O
  `traceparent` propaga-se nos cabeçalhos AMQP. Objetivo da demonstração: um `POST /flights` visto de ponta a ponta
  (REST → comando → dona → outbox → eventos → projeções de 3 serviços).
- **Métricas:** Actuator + Micrometer → **Prometheus** → **Grafana**. Dashboard com profundidade das filas,
  mensagens/s, DLQ, atraso das projeções, latência e erros por serviço. O RabbitMQ expõe métricas próprias
  (plugin `rabbitmq_prometheus`).
- **Logs:** estruturados, com `correlationId` e `traceId` (ELK fica para o nível 3).
- **Testes:**
  - Unitários de domínio (aproveitar os do A1).
  - Integração com **Testcontainers** (RabbitMQ, PostgreSQL, MongoDB, Redis reais).
  - **Pact** para os contratos de eventos.
  - **Postman** para os cenários de ponta a ponta. Como as escritas são assíncronas, os testes esperam pela
    projeção (*polling* com limite), em vez de assumirem que a leitura muda logo.

---

## 11. Tecnologias e justificação

| Tecnologia | Problema que resolve aqui | Nos acetatos? |
|---|---|---|
| RabbitMQ (AMQP 0-9-1) | Comunicação assíncrona entre serviços (obrigatório) | Sim (T6–T8, Lab 7) |
| Quorum queues + cluster de 3 nós | O broker não pode ser SPOF | Filas duráveis sim; quorum é extra |
| PostgreSQL | Escrita transacional (ACID), outbox, inbox, event store | Sim (T6) |
| MongoDB | Vistas de leitura desnormalizadas (polyglot persistence) | MongoDB citado (T6); uso em CQRS é aplicação nossa |
| Redis | Dados temporários com TTL (estado dos comandos) e cache das vistas dependentes da hora (unicorns, alertas) | Sim (T6, T9) |
| Transactional Outbox / Inbox | Não perder nem duplicar efeitos entre a BD e o broker | Idempotência sim (T6, T8); outbox é extra |
| Event Sourcing | Auditoria e histórico dos registos de manutenção | Sim (T6, T8) |
| Saga (coreografia) | Consistência entre Maintenance e Aircraft sem 2PC | Sim (T7, T8) |
| OpenTelemetry + Jaeger | Seguir um pedido através de mensagens assíncronas | Sim (T8, T9) |
| Prometheus + Grafana | Ver filas, atrasos e erros ao longo do tempo | Sim (T9) |
| OpenAPI + versionamento por URI | API externa documentada e evolutiva (`v1`/`v2`) | Sim (T9) |
| Pact | Contratos de eventos verificados sem arrancar o sistema todo | Sim (T9) |
| Testcontainers | Testes de integração com infraestrutura real | Extra |

**Alternativas a discutir na documentação:**
- Kafka vs RabbitMQ (log vs filas).
- Orquestração (Temporal/Camunda) vs coreografia.
- gRPC para comunicação interna (não usado: o enunciado obriga a AMQP).
- CDC com Debezium vs outbox por *polling*.
- Índices TTL do MongoDB em vez de Redis para o estado dos comandos (funciona, mas mistura dados temporários com as projeções).
- Separar escrita/leitura em processos (§5.2).

---

## 12. Nível 3 (só se sobrar tempo)
Por ordem de valor/esforço (proposta):
1. TLS + certificado de cliente no AMQP (reaproveita a CA do A1; continuidade do mTLS).
2. API Gateway replicado (Spring Cloud Gateway), que esconde as instâncias e a separação command/query.
3. Kubernetes (kind/minikube) com os mesmos contentores.
4. Kafka, gRPC, GraphQL, ELK, service mesh.

---

## 13. Estrutura do repositório (proposta)

```
SIDIS_Assignment2/
├─ pom.xml                    # agregador Maven (constrói tudo com um comando)
├─ aisafe-messaging/          # biblioteca de INFRAESTRUTURA partilhada (ver nota)
├─ auth-service/
├─ aircraft-service/          # cada serviço: api/ command/ query/ domain/ infrastructure/
├─ airports-service/
├─ routes-service/
├─ maintenance-service/
├─ flight-operations-service/
├─ contracts/pacts/           # ficheiros Pact dos eventos
├─ infra/                     # docker-compose.yml, rabbitmq/, prometheus/, grafana/
├─ postman/
└─ docs/                      # este documento, C4/C4+1, decisões, tolerância a falhas
```

**Nota sobre `aisafe-messaging` (proposta):** no A1 não havia módulo comum. No A2 a infraestrutura de mensagens
(envelope, outbox relay, inbox, retry/DLQ, propagação de trace, request-reply) seria igual em 6 serviços. A regra
seguida é a da T6/Newman: **partilha-se infraestrutura, nunca domínio**. Nenhum evento, entidade ou DTO de domínio
vive nessa biblioteca; cada serviço define as suas próprias classes para os eventos que consome (*tolerant reader*),
e o Pact garante que batem certo.

---

## 14. Divisão do trabalho
O Ruben começa e lidera, por isso fica com a base comum (de que todos dependem) e com o fluxo central do sistema
(Aircraft → Maintenance/Saga → Flight Ops). Assim não fica à espera de ninguém. Cada pessoa fica com serviços
inteiros, o que ajuda na avaliação individual.

**Fase 0 — base (Ruben, primeiro; os outros só começam os seus serviços depois disto):**
- Agregador Maven, cópia dos 6 serviços do A1 para o novo repositório, já sem a parte síncrona entre serviços.
- `aisafe-messaging`: envelope, outbox + relay, inbox, retry/DLQ, request-reply, propagação de trace.
- `infra/docker-compose.yml`: cluster RabbitMQ de 3 nós, PostgreSQL/MongoDB/Redis por instância, perfis.
- **Catálogo de eventos** (`docs/Eventos.md`): nome, routing key e payload de cada evento publicado. Com isto
  definido, cada um pode consumir eventos de serviços que ainda não estão feitos (testando com eventos de exemplo).
- Um serviço de referência feito de ponta a ponta (o Aircraft), que serve de modelo para os outros.

**Depois, em paralelo:**

| Pessoa | Trabalho | Padrões de destaque |
|---|---|---|
| **Ruben** | Fase 0 · **Aircraft** (incl. `/api/v2/unicorns`) · **Maintenance** · **Flight Ops** | Outbox/inbox, Event Sourcing, Saga por coreografia, CQRS separado em processos, estatísticas como projeções |
| **Tomás** | **Airports** · **Routes** · testes de contrato **Pact** | Cópias locais (Routes ← Airports), projeções, contratos de eventos |
| **Nunu** | **Auth** (replicação por eventos) · **observabilidade** (OTel/Jaeger, Prometheus/Grafana, dashboards) · **coleção Postman** · diagramas **C4/C4+1** | Tracing através do broker, métricas das filas, cenários de tolerância a falhas |

O Ruben revê as integrações (eventos entre serviços) antes de cada merge para a `main`.

---

## 15. O que fica para quem implementa
Nomes de classes e pacotes; intervalo do relay da outbox; regras exatas do humor dos unicorns; TTLs de retry; layout
dos dashboards; forma da reconstrução de projeções (§5.5); que endpoints do A1 se mantêm na `v1`. Tudo o que não
estiver aqui decide quem implementa, regista em `docs/Decisoes.md` e avisa o grupo.
