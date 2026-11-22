# Tolerância a Falhas — Cenários e Guião de Demonstração (AISafe A2)

Documento operacional dos cenários de falha previstos em [`Desenho-Arquitetura.md`](Desenho-Arquitetura.md) (§9). Cada
cenário indica o mecanismo arquitetural envolvido, o comportamento CAP, os passos exatos para reproduzir no sistema real
e a evidência observável (HTTP, RabbitMQ UI `http://localhost:15672`, Grafana `http://localhost:3000`, Jaeger
`http://localhost:16686`).

---

## Resumo dos cenários

| # | Cenário | Mecanismo | Evidência principal |
|---|---|---|---|
| 1 | Queda de um nó do RabbitMQ | Cluster de 3 nós + *Quorum Queues* (Raft) | Sistema continua operacional sem perda de mensagens |
| 2 | Instância dona parada durante escrita | Fila durável `<svc>.commands.<n>` + timeout → `202` | `202 Accepted` + `Location`; `PENDING` → `DONE` ao recuperar |
| 3 | Instância consumidora parada | Fila durável `<instância>.events` | Mensagens acumulam no Grafana/RabbitMQ e drenam ao regressar |
| 4 | Queda entre gravar na BD e publicar no broker | *Transactional Outbox* + *Publisher Confirms* | `aisafe_outbox` mantém `published_at IS NULL`; relay publica ao voltar |
| 5 | Entrega duplicada de mensagem/comando | *Inbox* idempotente + versão `aggregateVersion` | Efeito aplicado exatamente uma vez |
| 6 | Mensagem venenosa (*poison pill*) | Fila `.events.retry` (TTL 5 s) → `.events.dlq` (3 tentativas) | Fila principal não bloqueia; contador DLQ sobe no Grafana |
| 7 | Perda da BD de leitura (MongoDB apagado) | Reconstrução via `POST /api/v1/admin/events/replay` | Projeções voltam a ficar completas de forma idempotente |
| 8 | Saga de manutenção com Aircraft em baixo ou recusa | Coreografia + *holds* + `RequestTimeoutJob` (30 s) | Timeout → `CANCELLED`; ao voltar, Aircraft processa e liberta (converge) |
| 9 | Eventos fora de ordem | Verificação `aggregateVersion` nos projetores | Projeção ignora versão antiga e nunca regride |
| 10 | Réplica do Auth parada / alterações concorrentes | Evento `auth.user.changed` + *Last-Writer-Wins* | Login continua na réplica ativa; réplica parada converge ao voltar |
| 11 | Queda do stack de observabilidade (Jaeger/Prom/Grafana) | Desacoplamento fora do caminho crítico | 0 impacto nas operações HTTP ou AMQP |

---

## Pré-requisitos para os ensaios

```powershell
# Arrancar infraestrutura + observabilidade + 14 instâncias
.\scripts\deploy.ps1 -WithObservability

# Guardar tokens de demonstração (PowerShell)
$ADMIN = (Invoke-RestMethod -Method Post 'http://localhost:8011/api/v1/auth/login' -ContentType 'application/json' -Body '{"username":"admin","password":"admin123"}').token
$BO    = (Invoke-RestMethod -Method Post 'http://localhost:8011/api/v1/auth/login' -ContentType 'application/json' -Body '{"username":"backoffice","password":"bo123"}').token
$TECH  = (Invoke-RestMethod -Method Post 'http://localhost:8011/api/v1/auth/login' -ContentType 'application/json' -Body '{"username":"technician","password":"tech123"}').token
```

---

## Cenário 1 — Queda de um nó do cluster RabbitMQ

- **Objetivo:** provar que o broker não é ponto único de falha (SPOF).
- **Mecanismo:** cluster de 3 nós (`a2-rabbitmq-1/2/3`) com **quorum queues** (consenso Raft; maioria = 2 de 3) e lista
  de endereços `localhost:5672,localhost:5673,localhost:5674` nos clientes Spring AMQP.
- **Passos:**
  1. Parar um nó do cluster:
     ```powershell
     cd infra; docker compose stop rabbitmq-2; cd ..
     ```
  2. Abrir o Grafana (`http://localhost:3000`) → painel **RabbitMQ Nodes UP** passa de `3` para `2`.
  3. Criar uma aeronave em `aircraft-r1` (`POST http://localhost:8021/api/v1/aircrafts`) e confirmar leitura em
     `aircraft-r2` (`GET http://localhost:8022/api/v1/aircrafts/...`).
  4. Repor o nó:
     ```powershell
     cd infra; docker compose start rabbitmq-2; cd ..
     ```
- **Resultado esperado:** as escritas e projeções continuam a funcionar sem perda de mensagens; ao regressar,
  `rabbitmq-2` ressincroniza o log Raft automaticamente.

---

## Cenário 2 — Instância dona parada durante uma escrita (`202 Accepted`)

- **Objetivo:** provar que nenhuma escrita aceite se perde e que o cliente recebe feedback claro (CP por agregado com
  degradação graciosa).
- **Mecanismo:** cada instância declara as filas `<svc>.commands.1` e `<svc>.commands.2` (quorum, duráveis). Quando a
  dona não responde dentro do timeout (`2 s`), `CommandGateway` devolve `202 Accepted` com `Location: /api/v1/commands/{id}`
  e estado `PENDING` no Redis.
- **Passos:**
  1. Parar a janela de `aircraft-r2` (porta `8022`).
  2. Enviar para `aircraft-r1` (`8021`) o registo de uma aeronave cuja dona é `aircraft-r2` (ex.: `CS-PND`):
     ```powershell
     $resp = Invoke-WebRequest -Method Post 'http://localhost:8021/api/v1/aircrafts' `
       -Headers @{ Authorization = "Bearer $BO"; 'Content-Type' = 'application/json' } `
       -Body '{"registrationNumber":"CS-PND","modelName":"A320","manufacturingDate":"2023-06-01","seatingCapacity":160}'
     $resp.StatusCode          # 202
     $loc = $resp.Headers['Location']
     Invoke-RestMethod "http://localhost:8021$loc" -Headers @{ Authorization = "Bearer $BO" }  # state: PENDING
     ```
  3. Confirmar no RabbitMQ UI (`http://localhost:15672`) ou no Grafana (**RabbitMQ Queue Depth**) que existe `1`
     mensagem pronta na fila `aircraft.commands.2` com `0` consumidores.
  4. Confirmar que **as leituras continuam a funcionar** em `aircraft-r1` (AP).
  5. Voltar a arrancar `aircraft-r2`:
     ```powershell
     .\scripts\run.ps1 -Service aircraft -Replica 2 -NoBuild
     ```
  6. Repetir `GET http://localhost:8021$loc` → `state: DONE`, `httpStatus: 201`; confirmar `GET /api/v1/aircrafts/CS-PND`
     nas duas instâncias.
- **Nota Flight Ops:** o mesmo ensaio funciona parando `flightops-cmd-r1` (`8061`) enquanto `flightops-qry-r1/r2`
  (`8063/8064`) continuam a responder a 100% das leituras.

---

## Cenário 3 — Instância consumidora parada (acumulação na fila durável)

- **Objetivo:** demonstrar desacoplamento temporal entre produtores e consumidores.
- **Passos:**
  1. Parar `flightops-qry-r2` (`8064`).
  2. Agendar 2 voos em `flightops-cmd-r1` (`8061`).
  3. Observar no Grafana (**RabbitMQ Queue Depth**) que `flightops-qry-r2.events` acumula mensagens enquanto
     `flightops-qry-r1` já devolve os voos.
  4. Arrancar `flightops-qry-r2` (`.\scripts\run.ps1 -Service flightops -Replica 2 -Role query -NoBuild`): a fila drena
     a zero e ambos os voos ficam visíveis na `qry-r2`.

---

## Cenário 4 — Queda entre gravar na BD e publicar no broker (Transactional Outbox)

- **Objetivo:** garantir consistência atómica entre a persistência do agregado e a emissão de eventos (sem *dual writes*).
- **Mecanismo:** o agregado e o registo na tabela `aisafe_outbox` são gravados **na mesma transação PostgreSQL**
  (`@Transactional` + `Propagation.MANDATORY`). O `OutboxRelay` só preenche `published_at` após receber *publisher
  confirm* do RabbitMQ.
- **Verificação:**
  1. Parar temporariamente os 3 nós RabbitMQ (`docker compose stop rabbitmq-1 rabbitmq-2 rabbitmq-3`) ou inspecionar a
     métrica `aisafe_outbox_pending` no `/actuator/prometheus`.
  2. Se a instância sofrer uma falha súbita logo após o `COMMIT` no PostgreSQL e antes de o relay publicar, ao reiniciar
     o `OutboxRelay` lê todas as linhas com `published_at IS NULL` por ordem de `seq` e publica-as sem perda.
  3. Coberto também por teste automatizado em `aisafe-messaging` (`MessagingIntegrationTest.publishingOutsideATransactionIsRefused`).

---

## Cenário 5 — Entrega duplicada (Inbox idempotente)

- **Objetivo:** provar efeito *exactly-once* sobre uma rede/outbox *at-least-once*.
- **Mecanismo:** `aisafe_inbox (message_id, consumer)` é gravada na mesma transação que o efeito nos comandos
  (`CommandDispatcher`), na Saga (`AircraftSagaReplyHandler`, `MaintenanceSagaParticipant`) e na replicação do Auth
  (`UserReplicaEventHandler`).
- **Verificação:**
  - Automatizada em `MessagingIntegrationTest.aCommandDeliveredTwiceIsAppliedOnce`,
    `MessagingIntegrationTest.inboxRunsAnEffectOncePerMessageAndConsumer`,
    `AuthApiIntegrationTest.receivingRemoteUserEventReplicatesWithLwwAndInboxIdempotency` e `AirportApiIntegrationTest`.
  - No sistema real, chamar `POST /api/v1/admin/events/replay` várias vezes seguidas não duplica registos, aeronaves,
    utilizadores nem contagens nas projeções.

---

## Cenário 6 — Mensagem venenosa (*Poison Pill* → Retry com atraso → DLQ)

- **Objetivo:** evitar que uma mensagem corrompida ou com falha persistente bloqueie a fila de eventos da instância.
- **Mecanismo:** `EventDispatcher` usa `ack` manual; em exceção reencaminha para `<instância>.events.retry` (TTL `5 s`,
  *dead-letter* de volta à fila principal). Após `3` tentativas (ou JSON ilegível de imediato), estaciona na
  `<instância>.events.dlq` (*parking lot*) com cabeçalhos `x-aisafe-attempt` e `x-aisafe-error`, e incrementa o contador
  `aisafe_events_processed_total{outcome="dlq"}`.
- **Passos:**
  1. No RabbitMQ UI (`http://localhost:15672`), abrir a fila `aircraft-r1.events` e publicar manualmente uma mensagem
     com payload inválido (ex.: `{not-json}`).
  2. Observar nos logs de `aircraft-r1` (`Unreadable event message → DLQ`), na fila `aircraft-r1.events.dlq` (`1`
     mensagem) e no painel **Messages in DLQ (Parking Lot)** do Grafana (passa a vermelho).
  3. Confirmar que eventos válidos seguintes continuam a ser processados normalmente por `aircraft-r1`.
- **Cobertura automatizada:** `MessagingIntegrationTest.aFailingEventIsRetriedWithDelayAndThenParkedInTheDlq` e
  `OutboxTracePropagationTest`.

---

## Cenário 7 — Perda do MongoDB de leitura e reconstrução da projeção

- **Objetivo:** provar independência total entre modelos de escrita e leitura (CQRS) e capacidade de recuperação.
- **Passos:**
  1. Parar `aircraft-r2`, limpar a BD de leitura `aircraft` no contentor `a2-mongo-aircraft-r2`:
     ```powershell
     docker exec a2-mongo-aircraft-r2 mongosh aircraft --eval "db.dropDatabase()"
     ```
  2. Voltar a arrancar `aircraft-r2` e confirmar que `GET http://localhost:8022/api/v1/aircrafts` devolve lista vazia.
  3. Executar o *replay* das outboxes das instâncias de escrita (`aircraft-r1` e `aircraft-r2`, mais `routes` e
     `flightops-cmd` para reconstruir `route_view` e `flight_activity`):
     ```powershell
     foreach ($p in 8021, 8022, 8041, 8042, 8061, 8062) {
       Invoke-RestMethod -Method Post "http://localhost:$p/api/v1/admin/events/replay" -Headers @{ Authorization = "Bearer $ADMIN" }
     }
     ```
  4. Repetir `GET http://localhost:8022/api/v1/aircrafts` → toda a frota e projeções cruzadas estão integralmente
     reconstruídas.

---

## Cenário 8 — Saga de manutenção sem resposta (Timeout e Convergência)

- **Objetivo:** provar consistência eventual sem 2PC nem orquestrador central quando um participante está indisponível.
- **Passos:**
  1. Parar `aircraft-r2` (`8022`, dona da aeronave `CS-TVB`).
  2. Abrir registo de manutenção para `CS-TVB` em `maintenance-r1` (`8051`) → resposta `201 Created` com
     `status: REQUESTED`.
  3. Aguardar `30 s` (`aisafe.maintenance.saga-timeout`) e consultar `GET /api/v1/maintenance-records/{id}` →
     `RequestTimeoutJob` aplica o evento `MaintenanceCancelled` (`status: CANCELLED`) e publica
     `maintenance.record.cancelled`.
  4. Voltar a arrancar `aircraft-r2`: a fila `aircraft-r2.events` entrega `requested` e de seguida `cancelled` pela
     mesma ordem → `aircraft-r2` cria e remove o *hold*, mantendo `CS-TVB` em `AVAILABLE`. A eventual resposta tardia
     `maintenance-started` é ignorada pelo Maintenance porque o registo já está `CANCELLED`.
- **Verificação automatizada:** `MaintenanceSagaIntegrationTest` e `AircraftApiIntegrationTest`.

---

## Cenário 9 — Eventos fora de ordem

- **Objetivo:** impedir que um evento atrasado (ex.: vindo da fila de retry ou de um *replay*) faça a projeção regredir.
- **Mecanismo:** cada evento leva o estado completo (*event-carried state transfer*) e `aggregateVersion` (versão JPA
  ou versão do Event Store). Todos os projetores verificam `current == null || current.version < event.aggregateVersion`
  antes de gravar no MongoDB ou nas tabelas `*_ref`.
- **Verificação automatizada:** `RouteApiIntegrationTest` (evento antigo de aeroporto fechado/aberto ignorado),
  `AircraftProjector` e `AirportProjector`.

---

## Cenário 10 — Queda de uma réplica do Auth e resolução LWW

- **Objetivo:** demonstrar alta disponibilidade na autenticação e convergência assíncrona via `auth.user.changed`.
- **Passos:**
  1. Parar `auth-r2` (`8012`).
  2. Em `auth-r1` (`8011`), criar um utilizador (`POST /api/v1/auth/users`) e confirmar login em `auth-r1`.
  3. Arrancar `auth-r2` (`.\scripts\run.ps1 -Service auth -Replica 2 -NoBuild`): consome `auth.user.changed` da sua fila
     durável `auth-r2.events` (ou via `POST /api/v1/admin/events/replay` se a fila ainda não existia) e passa a aceitar o
     login do utilizador.
  4. Em caso de edição concorrente na `r1` e `r2`, ambas aplicam `SystemUser.isOlderThan(updatedAt, originInstance)`,
     convergindo para exatamente o mesmo estado.

---

## Cenário 11 — Queda do stack de observabilidade (sem impacto funcional)

- **Objetivo:** comprovar que Jaeger, Prometheus e Grafana estão fora do caminho crítico.
- **Passos:**
  1. Parar o perfil `obs`: `cd infra; docker compose --profile obs stop; cd ..`.
  2. Executar a coleção Postman (`01` a `07`): todos os fluxos CQRS, Saga, Event Sourcing e Auth continuam a passar
     normalmente (o exportador OTLP falha em *background* sem bloquear pedidos HTTP nem consumidores AMQP).
