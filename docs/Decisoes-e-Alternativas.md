# Decisões Arquiteturais, Modelo de Consistência e Alternativas (AISafe A2)

Documento de síntese técnica para suporte à avaliação e defesa individual do Assignment 2. Complementa o
[`Desenho-Arquitetura.md`](Desenho-Arquitetura.md), o catálogo [`Eventos.md`](Eventos.md) e os ficheiros
`<serviço>/docs/Decisoes.md`.

---

## 1. Evolução A1 (Síncrono) → A2 (Assíncrono / Event-Driven)

| Dimensão | Assignment 1 | Assignment 2 | Ganho obtido |
|---|---|---|---|
| Comunicação inter-serviços | HTTP/REST + mTLS + circuit breaker + failover | **AMQP (RabbitMQ)** — pub/sub (`aisafe.events`) e comandos (`aisafe.commands`) | Desacoplamento temporal e espacial; serviços respondem mesmo com dependências em baixo |
| Leituras entre réplicas | *Fan-out* paralelo a todos os pares (`X-Partial-Result`) | **Projeções locais em MongoDB** atualizadas por eventos | Elimina *fan-out* e respostas parciais; qualquer instância responde localmente |
| Escritas e unicidade | Escrita na réplica recetora + verificação P2P (parcial se par em baixo) | **Dona determinística (`hash(chave) mod 2`)** via fila durável + `202 Accepted` | Unicidade forte por agregado (matrícula, IATA, par de rota, sobreposição de voos) sem perda de comandos |
| Isolamento de dados | 1 PostgreSQL por instância | **Database-per-Instance poliglota**: PostgreSQL (escrita) + MongoDB (leitura) + Redis (temporário) | Otimização independente de escrita/leitura e isolamento completo por instância |
| Saga de manutenção | Orquestração síncrona por HTTP com compensação manual | **Coreografia por eventos** + *holds* no Aircraft + timeout de 30 s | Sem coordenador SPOF; conclusão sem compensação; convergência após falhas |
| Auditoria de manutenção | Tabela de estado mutável | **Event Sourcing** (event store append-only + snapshots + `?at=` + `/history`) | Histórico imutável de auditoria aeronáutica e reconstrução temporal |
| Replicação Auth | `PUT /internal/users` + anti-entropia periódica (60 s) | Evento `auth.user.changed` (Outbox/Inbox + LWW + replay) | Remoção total de REST interno e da lista estática `PEERS` |

---

## 2. Modelo de Consistência e Teorema CAP

O AISafe A2 não aplica uma escolha CAP única e cega a todo o sistema: **cada operação escolhe CP ou AP consoante as
suas invariantes de negócio**:

| Operação / Dado | Escolha CAP | Mecanismo | Comportamento sob falha ou partição |
|---|---|---|---|
| **Escritas num agregado de domínio** (aeronave, modelo, aeroporto, rota, registo, voo) | **CP por agregado** | Apenas a instância dona (`hash(chave) mod 2`) serializa alterações (`concurrentConsumers=1` na fila `<svc>.commands.<n>`) | Se a dona estiver em baixo, a recetora devolve `202 Accepted` e o comando fica na fila durável até a dona voltar — **não há escritas divergentes (*split-brain*)** |
| **Unicidade de chaves naturais e sobreposição de voos** | **Consistência forte na dona** | Chave de partição escolhida por invariante (matrícula em Aircraft/Flight Ops; IATA em Airports; `UUID("route:ORIG-DEST")` em Routes) | Duplicados e voos sobrepostos da mesma aeronave são sempre detetados localmente com `409 Conflict` |
| **Leituras CQRS** (`GET` em qualquer instância ou `flightops-qry`) | **AP — consistência eventual** | Cada instância mantém o seu MongoDB alimentado por `aisafe.events` | Leituras sempre disponíveis mesmo com instâncias de escrita paradas; o cabeçalho `X-Projection-Version` expõe a versão conhecida |
| **Validações entre serviços** (ex.: certificar modelo no Airports, criar rota no Routes, agendar voo no Flight Ops) | **AP — cópia local eventual** | Tabelas `*_ref` em PostgreSQL atualizadas por eventos | Operação continua disponível com o serviço de origem em baixo; janela de atraso (ms) mitigada por repetição (`422`) ou compensação (Saga) |
| **Transação distribuída Maintenance ↔ Aircraft** | **Consistência eventual com Saga** | Coreografia + tabela `aircraft_maintenance_holds` + `RequestTimeoutJob` (30 s) | Sem 2PC bloqueante; se o Aircraft falhar ou recusar, o registo converge para `CANCELLED` e a aeronave para `AVAILABLE` |
| **Utilizadores no Auth** | **AP + LWW** | Evento `auth.user.changed` via Outbox/Inbox + `updatedAt` (desempate por `originInstance`) | Qualquer réplica autentica e aceita alterações mesmo com a outra parada; estados convergem deterministicamente |

---

## 3. Padrões de Comunicação e Fiabilidade

1. **Publish/Subscribe (`aisafe.events`, exchange `topic`):** eventos de domínio com *Event-Carried State Transfer*
   (payload = estado completo do agregado + `aggregateVersion`). Cada instância tem a sua fila durável quorum
   (`<instância>.events`), permitindo múltiplos consumidores independentes sem acoplamento.
2. **Request-Reply sobre filas duráveis (`aisafe.commands`, exchange `direct`):** comandos enviados para
   `<serviço>.commands.<dona>` com `direct reply-to` e `correlationId`. Garante serialização por agregado e degradação
   para `202 Accepted` + `GET /api/v1/commands/{id}` (Redis, TTL 15 min) quando a dona está indisponível.
3. **Transactional Outbox + Publisher Confirms (`aisafe_outbox`):** gravação atómica do agregado + evento na mesma
   transação SQL; `OutboxRelay` publica por ordem e só marca `published_at` após confirmação Raft do cluster RabbitMQ
   (*at-least-once*). Mantém histórico para `POST /api/v1/admin/events/replay`.
4. **Idempotent Consumer / Inbox (`aisafe_inbox`):** deduplicação transacional por `(message_id, consumer)` para efeitos
   não idempotentes (comandos, Saga, Auth), combinada com controlo de versão `aggregateVersion` nos projetores →
   semântica efetiva *exactly-once*.
5. **Retry com atraso + Dead-Letter Queue (*Parking Lot*):** `<instância>.events.retry` (TTL 5 s com *dead-letter* de
   regresso à fila principal) → após 3 tentativas, `<instância>.events.dlq` com erro no cabeçalho, monitorizada no
   Grafana.
6. **Contratos de Eventos (*Consumer-Driven Contract Testing* — Pact V3):** 4 pactos em `contracts/pacts/` verificados
   automaticamente pelos dois lados no `./mvnw verify`, garantindo compatibilidade entre produtores e *tolerant readers*
   sem arrancar o sistema inteiro.
7. **Propagação de Contexto de Tracing (W3C `traceparent`):** capturado no `EventPublisher` durante a transação,
   persistido em `aisafe_outbox.traceparent`, reinjetado nos cabeçalhos AMQP pelo `OutboxRelay` e extraído pelos
   listeners Spring AMQP (`observationEnabled=true`) — unificando pedidos HTTP, comandos, outbox e projeções num único
   trace no Jaeger.

---

## 4. Discussão de Alternativas Arquiteturais

### 4.1 Message Broker: RabbitMQ (escolhido) vs. Apache Kafka
- **Porquê RabbitMQ:** o enunciado exige **AMQP** e *message broker*; RabbitMQ suporta nativamente AMQP 0-9-1, routing
  flexível por tópicos (`aircraft.model.*`), *request-reply* (`direct reply-to`) para comandos, filas de retry por TTL,
  DLQs por instância e alta disponibilidade via *quorum queues* (Raft) com baixo consumo de memória num portátil.
- **Quando escolher Kafka:** volumes massivos de *streaming* (centenas de milhares de eventos/s), retenção longa
  nativa como log imutável partilhado e *stream processing* (Kafka Streams/Flink). Contudo, Kafka não fala AMQP e não
  oferece *request-reply* nem routing por wildcards nativamente.

### 4.2 Separação CQRS: Papel configurável + Flight Ops separado (escolhido) vs. 12 aplicações separadas
- **Escolha:** código 100% desacoplado (`command/` vs `query/` com `@ConditionalOnCommandSide` / `@ConditionalOnQuerySide`
  e perfis Spring que excluem a BD do outro lado); **Flight Ops corre sempre separado** (`flightops-cmd-r1/r2` +
  `flightops-qry-r1/r2`), demonstrando escala independente real onde o rácio leitura/escrita é mais elevado, enquanto os
  restantes serviços correm em `AISAFE_ROLE=all` para manter a pegada em 14 JVMs (vs. 22–24 JVMs).
- **Alternativa:** separar todos os 5 serviços de domínio em 20 processos + 2 Auth = 22 JVMs. Não acrescenta valor
  arquitetural novo (o código já suporta separação por simples variável de ambiente) e tornaria a execução local inviável
  em portáteis com 16 GB de RAM.

### 4.3 Transactional Outbox: *Polling Relay* (escolhido) vs. CDC com Debezium
- **Escolha:** `OutboxRelay` em *polling* de 200 ms integrado em `aisafe-messaging`. Zero infraestrutura extra, fácil de
  depurar, suporta diretamente `POST /api/v1/admin/events/replay` e funciona identicamente em PostgreSQL e H2.
- **Alternativa (Debezium / WAL tailing):** menor latência e menos carga de `SELECT` na BD em sistemas de altíssimo débito,
  mas exigiria Kafka Connect + Debezium + conectores para cada uma das 12 BDs PostgreSQL — complexidade operacional
  desproporcional para este contexto.

### 4.4 Saga: Coreografia por eventos (escolhida) vs. Orquestração (Temporal / Camunda / Orquestrador dedicado)
- **Escolha:** coreografia entre `maintenance-service` e `aircraft-service` com *holds* no Aircraft e timeout de 30 s.
  O fluxo envolve apenas 2 serviços, não introduz um orquestrador (que teria de ser replicado para não ser SPOF) e o uso
  de *holds* torna a conclusão livre de compensação.
- **Alternativa (Orquestração):** preferível quando um processo de negócio envolve 4+ serviços com ramificações complexas
  e necessidade de visibilidade central do estado do workflow.

### 4.5 Estado de comandos e alertas temporais: Redis (escolhido) vs. Índices TTL do MongoDB
- **Escolha:** Redis sem persistência em disco (`--save "" --appendonly no`) para dados efémeros com TTL: estado dos
  comandos (`15 min`) e cache dos alertas dependentes da hora atual (`30 s`, invalidada por eventos). Se o Redis cair,
  nada crítico se perde (degradação graciosa para recálculo).
- **Alternativa (MongoDB TTL):** reduziria o número de contentores, mas misturaria estado efémero/operacional com
  projeções de domínio e teria pior latência de leitura/expiração (o monitor TTL do Mongo corre a cada 60 s, insuficiente
  para TTL de 30 s).

### 4.6 Comunicação interna: AMQP (escolhido) vs. gRPC
- **Escolha:** AMQP obrigatório pelo enunciado e adequado para desacoplamento assíncrono.
- **Alternativa (gRPC):** excelente para RPC síncrono de baixa latência com contratos Protobuf, mas mantém acoplamento
  temporal (se o destino estiver em baixo, a chamada falha imediatamente).

### 4.7 Autenticação entre serviços: JWT HS256 validado localmente (escolhido) vs. RS256 ou *Token Introspection*
- **Escolha:** JWT HS256 validado localmente nos 6 serviços, evitando que o `auth-service` seja SPOF ou gargalo em cada
  pedido.
- **Melhoria futura:** assinatura assimétrica **RS256** (apenas o Auth conhece a chave privada; os restantes validam com
  chave pública/JWKS), eliminando a partilha do segredo simétrico.
