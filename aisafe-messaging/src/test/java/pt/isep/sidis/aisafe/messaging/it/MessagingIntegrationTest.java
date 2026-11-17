package pt.isep.sidis.aisafe.messaging.it;

import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.MessagingNames;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import pt.isep.sidis.aisafe.messaging.it.TestMessagingApplication.CreateThing;
import pt.isep.sidis.aisafe.messaging.it.TestMessagingApplication.PoisonHandler;
import pt.isep.sidis.aisafe.messaging.it.TestMessagingApplication.RecordingHandler;
import pt.isep.sidis.aisafe.messaging.commands.CommandGateway;
import pt.isep.sidis.aisafe.messaging.commands.CommandMessage;
import pt.isep.sidis.aisafe.messaging.commands.CommandOutcome;
import pt.isep.sidis.aisafe.messaging.commands.CommandStatus;
import pt.isep.sidis.aisafe.messaging.commands.CommandStatusStore;
import pt.isep.sidis.aisafe.messaging.commands.Partitioner;
import pt.isep.sidis.aisafe.messaging.events.EventPublisher;
import pt.isep.sidis.aisafe.messaging.outbox.Inbox;
import pt.isep.sidis.aisafe.messaging.outbox.Outbox;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A biblioteca contra RabbitMQ, PostgreSQL e Redis reais (Testcontainers): outbox + relay com confirms, entrega aos
 * handlers, retry com atraso e DLQ, inbox, request-reply com a dona, 202 quando a dona não responde.
 * Esta instância é a dona 1 de 2 do serviço "test"; a dona 2 nunca arranca.
 */
@Testcontainers
@SpringBootTest(classes = TestMessagingApplication.class, properties = {
        "aisafe.messaging.service=test",
        "aisafe.messaging.instance-id=test-r1",
        "aisafe.messaging.instance-index=1",
        "aisafe.messaging.instances=2",
        "aisafe.messaging.command-timeout=2s",
        "aisafe.messaging.retry-delay=300ms",
        "aisafe.messaging.max-attempts=3",
        "aisafe.messaging.outbox-poll-interval=100ms"
})
class MessagingIntegrationTest {

    @Container
    @ServiceConnection
    static RabbitMQContainer rabbit = new RabbitMQContainer("rabbitmq:4.1-management");

    /** Estado dos comandos (com TTL) no Redis, como nas instâncias de leitura. */
    @Container
    @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired CommandGateway gateway;
    @Autowired Partitioner partitioner;
    @Autowired CommandStatusStore statuses;
    @Autowired RecordingHandler recorder;
    @Autowired PoisonHandler poison;
    @Autowired Outbox outbox;
    @Autowired Inbox inbox;
    @Autowired EventPublisher events;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired RabbitTemplate rabbitTemplate;
    @Autowired RabbitAdmin admin;
    @Autowired ObjectMapper json;

    @Test
    void commandStatusIsKeptInRedis() {
        assertThat(statuses).isInstanceOf(pt.isep.sidis.aisafe.messaging.commands.RedisCommandStatusStore.class);
    }

    /** Uma chave cuja dona é {@code owner}. */
    private String keyOwnedBy(int owner) {
        for (int i = 0; ; i++) {
            String key = "K-" + UUID.randomUUID();
            if (partitioner.ownerOf(key) == owner) return key;
        }
    }

    private static void await(String what, BooleanSupplier condition) throws InterruptedException {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(15));
        while (!condition.getAsBoolean()) {
            if (Instant.now().isAfter(deadline)) throw new AssertionError("Timed out waiting for: " + what);
            Thread.sleep(100);
        }
    }

    @Test
    void commandToTheOwnerIsAppliedRepliedAndItsEventsArePublishedThroughTheOutbox() throws Exception {
        String id = keyOwnedBy(1);

        CommandOutcome outcome = gateway.send("test.create", id, new CreateThing(id, "first"));

        assertThat(outcome).isInstanceOf(CommandOutcome.Done.class);
        CommandOutcome.Done done = (CommandOutcome.Done) outcome;
        assertThat(done.httpStatus()).isEqualTo(201);
        assertThat(done.aggregateId()).isEqualTo(id);
        assertThat(done.body().get("name").asString()).isEqualTo("first");

        await("event delivered", () -> recorder.received.stream().anyMatch(e -> e.aggregateId().equals(id)));
        EventEnvelope event = recorder.received.stream().filter(e -> e.aggregateId().equals(id)).findFirst().orElseThrow();
        assertThat(event.eventType()).isEqualTo("test.thing.created");
        assertThat(event.producer()).isEqualTo("test-r1");
        assertThat(event.causationId()).isEqualTo(outcome.commandId());
        await("outbox drained", () -> outbox.countPending() == 0);
        await("status DONE from the command.completed event", () -> statuses.find(outcome.commandId())
                .map(s -> s.state() == CommandStatus.State.DONE && s.aggregateId() != null).orElse(false));
    }

    @Test
    void businessRuleViolationIsARejectionWithItsHttpStatus() {
        String id = keyOwnedBy(1);
        gateway.send("test.create", id, new CreateThing(id, "once"));

        CommandOutcome again = gateway.send("test.create", id, new CreateThing(id, "twice"));
        CommandOutcome invalid = gateway.send("test.create", keyOwnedBy(1), new CreateThing("x", " "));

        assertThat(again).isInstanceOf(CommandOutcome.Rejected.class);
        assertThat(((CommandOutcome.Rejected) again).httpStatus()).isEqualTo(422);
        assertThat(((CommandOutcome.Rejected) invalid).httpStatus()).isEqualTo(400);
        assertThat(jdbc.queryForObject("SELECT name FROM things WHERE id = ?", String.class, id)).isEqualTo("once");
    }

    @Test
    void ownerDownMeansPendingAndTheCommandWaitsInTheOwnersDurableQueue() {
        String id = keyOwnedBy(2);
        String queue = MessagingNames.commandsQueue("test", 2);
        long before = admin.getQueueInfo(queue).getMessageCount();

        CommandOutcome outcome = gateway.send("test.create", id, new CreateThing(id, "later"));

        assertThat(outcome).isInstanceOf(CommandOutcome.Pending.class);
        assertThat(statuses.find(outcome.commandId())).get().extracting(CommandStatus::state)
                .isEqualTo(CommandStatus.State.PENDING);
        assertThat(admin.getQueueInfo(queue).getMessageCount()).isEqualTo(before + 1);
    }

    @Test
    void aCommandDeliveredTwiceIsAppliedOnce() throws Exception {
        String id = keyOwnedBy(1);
        CommandMessage command = new CommandMessage(UUID.randomUUID().toString(), "test.create", "test", id, "test-r2",
                Instant.now(), "corr", json.valueToTree(new CreateThing(id, "dup")));
        var message = MessageBuilder.withBody(json.writeValueAsBytes(command))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON).build();

        rabbitTemplate.send(MessagingNames.COMMANDS_EXCHANGE, MessagingNames.commandRoutingKey("test", 1), message);
        rabbitTemplate.send(MessagingNames.COMMANDS_EXCHANGE, MessagingNames.commandRoutingKey("test", 1), message);

        await("both deliveries consumed", () -> admin.getQueueInfo(MessagingNames.commandsQueue("test", 1)).getMessageCount() == 0
                && inbox.alreadyProcessed(command.commandId(), "commands"));
        Thread.sleep(500);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM things WHERE id = ?", Integer.class, id)).isEqualTo(1);
        assertThat(recorder.received.stream().filter(e -> e.aggregateId().equals(id)).count()).isLessThanOrEqualTo(1);
    }

    @Test
    void aFailingEventIsRetriedWithDelayAndThenParkedInTheDlq() throws Exception {
        String dlq = MessagingNames.deadLetterQueue("test-r1");
        long before = admin.getQueueInfo(dlq).getMessageCount();
        int attemptsBefore = poison.attempts.get();

        tx.executeWithoutResult(s -> events.publish("test.poison.created", "P1", 1, java.util.Map.of("x", 1)));

        await("event parked in the DLQ", () -> admin.getQueueInfo(dlq).getMessageCount() == before + 1);
        assertThat(poison.attempts.get() - attemptsBefore).isEqualTo(3);
    }

    @Test
    void publishingOutsideATransactionIsRefused() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> events.publish("test.thing.created", "X", 1, "y"))
                .isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
    }

    @Test
    void inboxRunsAnEffectOncePerMessageAndConsumer() {
        AtomicInteger effects = new AtomicInteger();
        String messageId = UUID.randomUUID().toString();

        tx.executeWithoutResult(s -> inbox.runOnce(messageId, "saga", effects::incrementAndGet));
        tx.executeWithoutResult(s -> inbox.runOnce(messageId, "saga", effects::incrementAndGet));
        tx.executeWithoutResult(s -> inbox.runOnce(messageId, "other-consumer", effects::incrementAndGet));

        assertThat(effects.get()).isEqualTo(2);
    }
}
