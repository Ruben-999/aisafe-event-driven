package pt.isep.sidis.aisafe.messaging.events;

import org.slf4j.MDC;
import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.MessagingNames;
import pt.isep.sidis.aisafe.messaging.outbox.Outbox;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.util.UUID;

/**
 * Publica eventos de domínio <b>através da outbox</b>: nunca envia diretamente para o broker. Tem de ser chamado
 * dentro da transação que altera o agregado (senão lança {@code IllegalTransactionStateException}).
 *
 * <p>O payload deve levar o <b>estado completo</b> do agregado depois da alteração (event-carried state transfer):
 * assim cada consumidor só precisa do último evento de cada agregado e tolera duplicados e reordenação.</p>
 */
public class EventPublisher {

    private final Outbox outbox;
    private final ObjectMapper json;
    private final Clock clock;
    private final String producer;

    public EventPublisher(Outbox outbox, ObjectMapper json, Clock clock, String producer) {
        this.outbox = outbox;
        this.json = json;
        this.clock = clock;
        this.producer = producer;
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
                eventType, aggregateId, json.writeValueAsString(envelope));
        return envelope;
    }
}
