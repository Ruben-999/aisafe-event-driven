package pt.isep.sidis.aisafe.messaging.events;

import pt.isep.sidis.aisafe.messaging.EventEnvelope;

import java.util.List;

/**
 * Consumidor de eventos. Basta declarar um bean que implemente esta interface: a biblioteca liga a fila desta
 * instância às routing keys de {@link #routingPatterns()} e entrega cada evento a todos os handlers que o aceitam.
 *
 * <p>Uma exceção faz o evento voltar a ser tentado mais tarde (retry com atraso) e, ao fim de N tentativas, ir para a
 * DLQ desta instância. Por isso o tratamento tem de ser idempotente (versão do agregado ou {@code Inbox}).</p>
 */
public interface EventHandler {

    /** Padrões de routing key a subscrever ({@code *} = uma palavra, {@code #} = zero ou mais), ex. {@code aircraft.#}. */
    List<String> routingPatterns();

    /** Nome estável do consumidor (usado na inbox e nos logs). */
    default String name() {
        return getClass().getSimpleName();
    }

    /** Se este handler trata o tipo de evento (por omissão: os que correspondem aos padrões). */
    default boolean supports(String eventType) {
        return routingPatterns().stream().anyMatch(p -> TopicPattern.matches(p, eventType));
    }

    void handle(EventEnvelope event);
}
