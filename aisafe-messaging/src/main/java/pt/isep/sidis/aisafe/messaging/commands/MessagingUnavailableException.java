package pt.isep.sidis.aisafe.messaging.commands;

/** O broker não aceitou o comando (cluster em baixo): o serviço deve responder 503. */
public class MessagingUnavailableException extends RuntimeException {

    public MessagingUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
