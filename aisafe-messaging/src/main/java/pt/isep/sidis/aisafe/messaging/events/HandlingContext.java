package pt.isep.sidis.aisafe.messaging.events;

import pt.isep.sidis.aisafe.messaging.EventEnvelope;

/**
 * Evento ou comando que está a ser processado nesta thread. Permite que os eventos publicados durante o
 * processamento herdem o {@code correlationId} e tenham como {@code causationId} a mensagem que os causou.
 */
public final class HandlingContext {

    private static final ThreadLocal<EventEnvelope> EVENT = new ThreadLocal<>();
    private static final ThreadLocal<String> COMMAND = new ThreadLocal<>();

    private HandlingContext() {}

    public static EventEnvelope current() {
        return EVENT.get();
    }

    public static String currentCommandId() {
        return COMMAND.get();
    }

    static void enterEvent(EventEnvelope envelope) {
        EVENT.set(envelope);
    }

    static void exitEvent() {
        EVENT.remove();
    }

    public static void enterCommand(String commandId) {
        COMMAND.set(commandId);
    }

    public static void exitCommand() {
        COMMAND.remove();
    }
}
