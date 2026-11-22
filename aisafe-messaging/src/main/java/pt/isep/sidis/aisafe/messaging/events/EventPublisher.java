package pt.isep.sidis.aisafe.messaging.events;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.slf4j.MDC;
import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.MessagingNames;
import pt.isep.sidis.aisafe.messaging.outbox.Outbox;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Publica eventos de domínio <b>através da outbox</b>: nunca envia diretamente para o broker. Tem de ser chamado
 * dentro da transação que altera o agregado (senão lança {@code IllegalTransactionStateException}).
 *
 * <p>O payload deve levar o <b>estado completo</b> do agregado depois da alteração (event-carried state transfer):
 * assim cada consumidor só precisa do último evento de cada agregado e tolera duplicados e reordenação.</p>
 *
 * <p>Quando existe um span ativo (OpenTelemetry / Micrometer Tracing), o cabeçalho W3C {@code traceparent} é guardado
 * na linha da outbox para que o {@code OutboxRelay} mantenha o trace distribuído contínuo através do broker.</p>
 */
public class EventPublisher {

    private final Outbox outbox;
    private final ObjectMapper json;
    private final Clock clock;
    private final String producer;
    private final Tracer tracer;
    private final Propagator propagator;

    public EventPublisher(Outbox outbox, ObjectMapper json, Clock clock, String producer) {
        this(outbox, json, clock, producer, null, null);
    }

    public EventPublisher(Outbox outbox, ObjectMapper json, Clock clock, String producer,
                          Tracer tracer, Propagator propagator) {
        this.outbox = outbox;
        this.json = json;
        this.clock = clock;
        this.producer = producer;
        this.tracer = tracer;
        this.propagator = propagator;
    }

    /**
     * @param eventType        routing key completa, ex. {@code aircraft.aircraft.registered}
     * @param aggregateId      identidade do agregado
     * @param aggregateVersion versão do agregado depois desta alteração
     * @param payload          estado do agregado (serializado em JSON)
     * @return o envelope gravado
     */
    public EventEnvelope publish(String eventType, String aggregateId, long aggregateVersion, Object payload) {
        return publish(eventType, 1, aggregateId, aggregateVersion, payload);
    }

    public EventEnvelope publish(String eventType, int schemaVersion, String aggregateId, long aggregateVersion,
                                 Object payload) {
        EventEnvelope current = HandlingContext.current();
        String correlationId = current != null ? current.correlationId() : MDC.get("requestId");
        String causationId = current != null ? current.eventId() : HandlingContext.currentCommandId();
        EventEnvelope envelope = new EventEnvelope(UUID.randomUUID().toString(), eventType, schemaVersion, aggregateId,
                aggregateVersion, clock.instant(), producer,
                correlationId != null ? correlationId : UUID.randomUUID().toString(), causationId,
                json.valueToTree(payload));
        outbox.append(envelope.eventId(), MessagingNames.EVENTS_EXCHANGE, MessagingNames.eventRoutingKey(eventType),
                eventType, aggregateId, json.writeValueAsString(envelope), currentTraceparent());
        return envelope;
    }

    private String currentTraceparent() {
        if (tracer == null) return null;
        Span span = tracer.currentSpan();
        if (span == null) return null;
        TraceContext context = span.context();
        if (context == null) return null;
        if (propagator != null) {
            Map<String, String> carrier = new HashMap<>();
            propagator.inject(context, carrier, Map::put);
            String header = carrier.get(MessagingNames.HEADER_TRACEPARENT);
            if (header != null && !header.isBlank()) {
                return header;
            }
        }
        String traceId = context.traceId();
        String spanId = context.spanId();
        if (traceId == null || spanId == null) return null;
        String flags = Boolean.TRUE.equals(context.sampled()) ? "01" : "00";
        return "00-" + traceId + "-" + spanId + "-" + flags;
    }
}
