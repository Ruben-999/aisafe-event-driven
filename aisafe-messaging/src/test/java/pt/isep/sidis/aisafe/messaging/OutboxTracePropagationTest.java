package pt.isep.sidis.aisafe.messaging;

import com.rabbitmq.client.Channel;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import pt.isep.sidis.aisafe.messaging.events.EventDispatcher;
import pt.isep.sidis.aisafe.messaging.events.EventHandler;
import pt.isep.sidis.aisafe.messaging.events.EventPublisher;
import pt.isep.sidis.aisafe.messaging.outbox.MessagingSchema;
import pt.isep.sidis.aisafe.messaging.outbox.Outbox;
import pt.isep.sidis.aisafe.messaging.outbox.OutboxRelay;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class OutboxTracePropagationTest {

    private static final String TRACE_ID = "0af7651916cd43dd8448eb211c80319c";
    private static final String SPAN_ID = "b7ad6b7169203331";
    private static final String EXPECTED_TRACEPARENT = "00-" + TRACE_ID + "-" + SPAN_ID + "-01";

    private Outbox outbox;
    private TransactionTemplate tx;
    private ObjectMapper json;
    private Clock clock;

    @BeforeEach
    void setUp() {
        var ds = new SingleConnectionDataSource("jdbc:h2:mem:outboxtrace_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "", true);
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        new MessagingSchema(jdbc).afterPropertiesSet();
        clock = Clock.fixed(Instant.parse("2026-11-22T12:00:00Z"), ZoneOffset.UTC);
        outbox = new Outbox(jdbc, clock);
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        json = new ObjectMapper();
    }

    @Test
    void eventPublisherStoresTraceparentAndOutboxRelayPropagatesItInAmqpHeaders() {
        Tracer tracer = mock(Tracer.class);
        Span span = mock(Span.class);
        TraceContext ctx = mock(TraceContext.class);
        when(tracer.currentSpan()).thenReturn(span);
        when(span.context()).thenReturn(ctx);
        when(ctx.traceId()).thenReturn(TRACE_ID);
        when(ctx.spanId()).thenReturn(SPAN_ID);
        when(ctx.sampled()).thenReturn(Boolean.TRUE);

        EventPublisher publisher = new EventPublisher(outbox, json, clock, "flightops-cmd-r1", tracer, null);
        tx.executeWithoutResult(status ->
                publisher.publish("flightops.flight.scheduled", "flight-1", 0, Map.of("id", "flight-1")));

        List<Outbox.Entry> pending = outbox.pending(10);
        assertThat(pending).hasSize(1);
        assertThat(pending.get(0).traceparent()).isEqualTo(EXPECTED_TRACEPARENT);

        RabbitTemplate rabbit = mock(RabbitTemplate.class);
        doAnswer(inv -> {
            CorrelationData cd = inv.getArgument(3);
            cd.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbit).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));

        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        OutboxRelay relay = new OutboxRelay(outbox, rabbit, Duration.ofSeconds(2), meters);
        assertThat(relay.publishPending()).isEqualTo(1);
        assertThat(outbox.countPending()).isZero();

        ArgumentCaptor<Message> sent = ArgumentCaptor.forClass(Message.class);
        verify(rabbit).send(eq(MessagingNames.EVENTS_EXCHANGE), eq("flightops.flight.scheduled"), sent.capture(), any());
        assertThat(sent.getValue().getMessageProperties().getHeaders().get(MessagingNames.HEADER_TRACEPARENT))
                .isEqualTo(EXPECTED_TRACEPARENT);
        assertThat(meters.get("aisafe.outbox.published").tag("eventType", "flightops.flight.scheduled").counter().count())
                .isEqualTo(1.0);
    }

    @Test
    void eventDispatcherRecordsProcessedAndRetryMetrics() throws Exception {
        RabbitTemplate rabbit = mock(RabbitTemplate.class);
        Channel channel = mock(Channel.class);
        SimpleMeterRegistry meters = new SimpleMeterRegistry();

        EventHandler okHandler = new EventHandler() {
            @Override public List<String> routingPatterns() { return List.of("test.ok"); }
            @Override public void handle(EventEnvelope event) {}
        };
        EventHandler failingHandler = new EventHandler() {
            @Override public List<String> routingPatterns() { return List.of("test.fail"); }
            @Override public void handle(EventEnvelope event) { throw new IllegalStateException("boom"); }
        };

        EventDispatcher dispatcher = new EventDispatcher(List.of(okHandler, failingHandler), json, rabbit, "svc-r1", 2, meters);

        EventEnvelope okEnv = new EventEnvelope(UUID.randomUUID().toString(), "test.ok", 1, "1", 0, clock.instant(),
                "prod", "corr", null, json.valueToTree(Map.of("a", 1)));
        Message okMsg = MessageBuilder.withBody(json.writeValueAsBytes(okEnv))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON).build();
        okMsg.getMessageProperties().setDeliveryTag(1L);
        dispatcher.onMessage(okMsg, channel);

        EventEnvelope failEnv = new EventEnvelope(UUID.randomUUID().toString(), "test.fail", 1, "2", 0, clock.instant(),
                "prod", "corr", null, json.valueToTree(Map.of("a", 2)));
        Message failMsg = MessageBuilder.withBody(json.writeValueAsBytes(failEnv))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON).build();
        failMsg.getMessageProperties().setDeliveryTag(2L);
        dispatcher.onMessage(failMsg, channel);

        assertThat(meters.get("aisafe.events.processed").tag("eventType", "test.ok").tag("outcome", "ok").counter().count())
                .isEqualTo(1.0);
        assertThat(meters.get("aisafe.events.processed").tag("eventType", "test.fail").tag("outcome", "retry").counter().count())
                .isEqualTo(1.0);
    }
}
