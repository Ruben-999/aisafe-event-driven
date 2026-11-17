package pt.isep.sidis.aisafe.messaging.commands;

/**
 * Recusa de um comando com um código HTTP explícito. Do lado de quem enviou (controlador), é também a exceção
 * lançada quando a dona recusou, para o {@code GlobalExceptionHandler} responder com esse código.
 */
public class CommandRejectedException extends RuntimeException {

    private final int httpStatus;

    public CommandRejectedException(int httpStatus, String message) {
        super(message);
        this.httpStatus = httpStatus;
    }

    public int httpStatus() {
        return httpStatus;
    }
}
