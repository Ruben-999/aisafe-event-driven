package pt.isep.sidis.aisafe.messaging.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import pt.isep.sidis.aisafe.messaging.MessagingNames;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * Publica as mensagens pendentes da outbox, por ordem, com <i>publisher confirms</i>: só marca uma mensagem como
 * publicada depois de o broker confirmar que a recebeu (e a guardou nas filas quorum). Se o broker não confirmar,
 * pára o lote e tenta outra vez no ciclo seguinte, para não trocar a ordem dos eventos.
 */
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final int BATCH = 100;

    private final Outbox outbox;
    private final RabbitTemplate rabbit;
    private final Duration confirmTimeout;

    public OutboxRelay(Outbox outbox, RabbitTemplate rabbit, Duration confirmTimeout) {
        this.outbox = outbox;
        this.rabbit = rabbit;
        this.confirmTimeout = confirmTimeout;
    }

    /** Chamado periodicamente (ver a auto-configuração). Devolve quantas mensagens publicou. */
    public int publishPending() {
        int published = 0;
        for (Outbox.Entry entry : outbox.pending(BATCH)) {
            if (!publish(entry)) {
                break;
            }
            outbox.markPublished(entry.seq());
            published++;
        }
        return published;
    }

    /** Volta a publicar uma mensagem já publicada (reconstrução de projeções). */
    public boolean republish(Outbox.Entry entry) {
        return publish(entry);
    }

    private boolean publish(Outbox.Entry entry) {
        Message message = MessageBuilder.withBody(entry.body().getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setContentEncoding(StandardCharsets.UTF_8.name())
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .setMessageId(entry.messageId())
                .setType(entry.type())
                .setHeader(MessagingNames.HEADER_EVENT_TYPE, entry.type())
                .build();
        CorrelationData correlation = new CorrelationData(entry.messageId());
        try {
            rabbit.send(entry.exchange(), entry.routingKey(), message, correlation);
            CorrelationData.Confirm confirm = correlation.getFuture().get(confirmTimeout.toMillis(), TimeUnit.MILLISECONDS);
            if (!confirm.ack()) {
                log.warn("Broker refused outbox message {} ({}): {}", entry.messageId(), entry.type(), confirm.reason());
                return false;
            }
            return true;
        } catch (Exception e) {
            log.warn("Outbox message {} ({}) not published yet: {}", entry.messageId(), entry.type(), e.toString());
            return false;
        }
    }
}
