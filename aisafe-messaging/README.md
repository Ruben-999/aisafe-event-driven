# aisafe-messaging

Infraestrutura de mensagens partilhada pelos 6 serviços. **Só infraestrutura, nunca domínio**: nenhum evento,
entidade ou DTO de um serviço vive aqui (Desenho §13). Liga-se sozinha (auto-configuração) por estar no classpath.

## O que dá

| Peça | Para quê | Desenho |
|---|---|---|
| `EventPublisher` | publicar eventos **pela outbox** (na transação do comando) | §6.3 |
| `OutboxRelay` | publica a outbox por ordem, com *publisher confirms* | §6.3 |
| `EventHandler` | consumir eventos: declarar um bean, a fila desta instância é ligada às routing keys | §6.1 |
| retry / DLQ | handler falha → `<instância>.events.retry` (TTL) → volta; ao fim de 3 → `<instância>.events.dlq` | §6.1 |
| `Inbox` | efeito exatamente uma vez (passos de Saga) | §6.3 |
| `CommandGateway` | enviar um comando à instância dona (hash da chave), request-reply com prazo → 201/4xx ou 202 | §5.3 |
| `CommandHandler` | tratar um comando na dona (transação com inbox + outbox) | §5.3 |
| `CommandStatusStore` + `GET /api/v1/commands/{id}` | estado do comando no Redis com TTL | §5.4 |
| `@ConditionalOnCommandSide` / `@ConditionalOnQuerySide` | beans só num dos lados do CQRS (`aisafe.role`) | §5.2 |
| Observabilidade (`traceparent` + Micrometer) | guarda e reinjeta W3C `traceparent` na outbox → AMQP; métricas `aisafe.outbox.*` e `aisafe.events.processed` | §10 |

## Configuração mínima de um serviço

```properties
aisafe.instance.id=${INSTANCE_ID:aircraft-r1}
aisafe.role=${AISAFE_ROLE:all}
aisafe.messaging.service=aircraft
aisafe.messaging.instance-id=${aisafe.instance.id}
aisafe.messaging.instance-index=${AISAFE_INSTANCE_INDEX:1}
aisafe.messaging.instances=2

spring.rabbitmq.addresses=${RABBIT_ADDRESSES:localhost:5672,localhost:5673,localhost:5674}
spring.rabbitmq.username=${RABBIT_USER:aisafe}
spring.rabbitmq.password=${RABBIT_PASSWORD:aisafe-dev}
```

Nos testes sem broker: `aisafe.messaging.listeners-enabled=false` e `aisafe.messaging.relay-enabled=false`
(ou usar Testcontainers, como em `src/test/.../it/MessagingIntegrationTest`).

## Exemplos

Publicar (dentro do `@Transactional` que altera o agregado; payload = estado completo do agregado):

```java
events.publish("aircraft.aircraft.status-changed", aircraft.registration(), aircraft.version(), AircraftState.of(aircraft));
```

Consumir (cópia local / projeção; idempotente pela versão):

```java
@Component @ConditionalOnQuerySide
class AircraftProjector implements EventHandler {
    public List<String> routingPatterns() { return List.of("aircraft.aircraft.*"); }
    public void handle(EventEnvelope e) { /* upsert no Mongo só se e.aggregateVersion() > versão guardada */ }
}
```

Comando (controlador → dona):

```java
CommandOutcome outcome = commands.send("aircraft.register", registration, request);
// Done → 201 com o body; Rejected → código da recusa; Pending → 202 + Location: /api/v1/commands/{id}
```

## Topologia criada

- `aisafe.events` (topic) e `aisafe.commands` (direct), duráveis.
- Por instância: `<id>.events`, `<id>.events.retry`, `<id>.events.dlq` (quorum).
- Por serviço: `<serviço>.commands.1` e `.2` (quorum), declaradas por **todas** as instâncias — um comando para uma
  dona que está em baixo fica na fila dela até voltar.
- Tabelas `aisafe_outbox` e `aisafe_inbox` criadas na BD de escrita da instância.
