package pt.isep.sidis.aisafe.messaging;

/**
 * Nomes da topologia AMQP (Desenho §6.1). Todos os serviços usam estes nomes; nenhum serviço conhece as filas de
 * outro, só as routing keys dos eventos que quer receber.
 */
public final class MessagingNames {

    /** Eventos de domínio (pub/sub), routing key {@code <contexto>.<agregado>.<evento>}. */
    public static final String EVENTS_EXCHANGE = "aisafe.events";
    /** Comandos para a instância dona, routing key {@code <serviço>.<n>}. */
    public static final String COMMANDS_EXCHANGE = "aisafe.commands";

    public static final String HEADER_ATTEMPT = "x-aisafe-attempt";
    public static final String HEADER_ERROR = "x-aisafe-error";
    public static final String HEADER_COMMAND_TYPE = "x-aisafe-command-type";
    public static final String HEADER_EVENT_TYPE = "x-aisafe-event-type";
    /** Cabeçalho W3C Trace Context propagado da outbox para o RabbitMQ e consumidores (Desenho §6.2, §10). */
    public static final String HEADER_TRACEPARENT = "traceparent";

    private MessagingNames() {}

    /** Fila de eventos de UMA instância: cada instância recebe todos os eventos que subscreve (pub/sub). */
    public static String eventsQueue(String instanceId) {
        return instanceId + ".events";
    }

    public static String retryQueue(String instanceId) {
        return instanceId + ".events.retry";
    }

    public static String deadLetterQueue(String instanceId) {
        return instanceId + ".events.dlq";
    }

    /**
     * Fila de comandos da dona {@code n} de um serviço. Tem nome pelo número da dona (e não pela instância) para que
     * qualquer instância a possa declarar: um comando para uma dona que ainda não arrancou fica na fila à espera.
     */
    public static String commandsQueue(String service, int ownerIndex) {
        return service + ".commands." + ownerIndex;
    }

    public static String commandRoutingKey(String service, int ownerIndex) {
        return service + "." + ownerIndex;
    }

    /** Routing key de um evento: o tipo já inclui o contexto (ex. {@code aircraft.aircraft.registered}). */
    public static String eventRoutingKey(String eventType) {
        return eventType;
    }
}
