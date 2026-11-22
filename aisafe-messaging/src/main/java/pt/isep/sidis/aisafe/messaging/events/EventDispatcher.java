package pt.isep.sidis.aisafe.messaging.events;

import com.rabbitmq.client.Channel;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.api.ChannelAwareMessageListener;
import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.MessagingNames;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.List;

/**
 * Consome a fila de eventos desta instância e entrega cada evento aos {@link EventHandler}s que o aceitam.
 *
 * <p><b>Falhas (Desenho §6.1):</b> se um handler lançar exceção, o evento é reenviado para a fila de retry desta
 * instância (TTL → volta à fila principal, ou seja, retry com atraso). Ao fim de {@code maxAttempts} tentativas vai
 * para a DLQ (<i>parking lot</i>) com o erro num cabeçalho, para não bloquear os eventos seguintes. Uma mensagem
 * ilegível vai logo para a DLQ.</p>
 *
 * <p>Ack manual, só depois de tratar (ou de reencaminhar para retry/DLQ): se a instância cair a meio, o broker
 * volta a entregar o evento.</p>
 */
public class EventDispatcher implements ChannelAwareMessageListener {

    private static final Logger log = LoggerFactory.getLogger(EventDispatcher.class);

    private final List<EventHandler> handlers;
    private final ObjectMapper json;
    private final RabbitTemplate rabbit;
    private final String instanceId;
    private final int maxAttempts;
    private final MeterRegistry meters;

    public EventDispatcher(List<EventHandler> handlers, ObjectMapper json, RabbitTemplate rabbit, String instanceId,
                           int maxAttempts) {
        this(handlers, json, rabbit, instanceId, maxAttempts, null);
    }

    public EventDispatcher(List<EventHandler> handlers, ObjectMapper json, RabbitTemplate rabbit, String instanceId,
                           int maxAttempts, MeterRegistry meters) {
        this.handlers = List.copyOf(handlers);
        this.json = json;
        this.rabbit = rabbit;
        this.instanceId = instanceId;
        this.maxAttempts = maxAttempts;
        this.meters = meters;
    }

    @Override
    public void onMessage(Message message, Channel channel) throws IOException {
        long tag = message.getMessageProperties().getDeliveryTag();
        EventEnvelope event;
        try {
            event = json.readValue(message.getBody(), EventEnvelope.class);
        } catch (RuntimeException unreadable) {
            log.error("Unreadable event message {} → DLQ: {}", message.getMessageProperties().getMessageId(), unreadable.toString());
            record("unknown", "dlq");
            forward(message, MessagingNames.deadLetterQueue(instanceId), 0, "unreadable: " + unreadable.getMessage(), channel, tag);
            return;
        }
        try {
            dispatch(event);
            channel.basicAck(tag, false);
            record(event.eventType(), "ok");
        } catch (RuntimeException failure) {
            int attempt = attemptOf(message) + 1;
            if (attempt < maxAttempts) {
                log.warn("Event {} ({}) failed on attempt {}/{} → retry later: {}", event.eventId(), event.eventType(),
                        attempt, maxAttempts, failure.toString());
                record(event.eventType(), "retry");
                forward(message, MessagingNames.retryQueue(instanceId), attempt, failure.toString(), channel, tag);
            } else {
                log.error("Event {} ({}) failed {} times → DLQ: {}", event.eventId(), event.eventType(), attempt,
                        failure.toString());
                record(event.eventType(), "dlq");
                forward(message, MessagingNames.deadLetterQueue(instanceId), attempt, failure.toString(), channel, tag);
            }
        }
    }

    private void record(String eventType, String outcome) {
        if (meters != null) {
            meters.counter("aisafe.events.processed", "eventType", eventType, "outcome", outcome).increment();
        }
    }

    /** Entrega o evento a todos os handlers que o aceitam (também usado nos testes). */
    public void dispatch(EventEnvelope event) {
        HandlingContext.enterEvent(event);
        MDC.put("requestId", event.correlationId());
        try {
            for (EventHandler handler : handlers) {
                if (handler.supports(event.eventType())) {
                    handler.handle(event);
                }
            }
        } finally {
            MDC.remove("requestId");
            HandlingContext.exitEvent();
        }
    }

    /** Reenvia uma cópia para retry/DLQ e só depois confirma o original; se o reenvio falhar, devolve-o à fila. */
    private void forward(Message original, String queue, int attempt, String error, Channel channel, long tag)
            throws IOException {
        try {
            MessageProperties props = original.getMessageProperties();
            props.setHeader(MessagingNames.HEADER_ATTEMPT, attempt);
            props.setHeader(MessagingNames.HEADER_ERROR, truncate(error));
            rabbit.send("", queue, new Message(original.getBody(), props));
            channel.basicAck(tag, false);
        } catch (RuntimeException e) {
            log.error("Could not forward message to {}: {} — requeueing", queue, e.toString());
            channel.basicNack(tag, false, true);
        }
    }

    private static int attemptOf(Message message) {
        Object value = message.getMessageProperties().getHeaders().get(MessagingNames.HEADER_ATTEMPT);
        return value instanceof Number n ? n.intValue() : 0;
    }

    private static String truncate(String s) {
        return s == null || s.length() <= 500 ? s : s.substring(0, 500);
    }
}
