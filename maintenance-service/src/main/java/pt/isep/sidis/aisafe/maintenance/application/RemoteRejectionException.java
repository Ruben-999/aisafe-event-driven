package pt.isep.sidis.aisafe.maintenance.application;

/**
 * Outra réplica (ou outro componente) recusou o pedido com um erro do cliente (400, 409, 422...).
 * O código e a mensagem são devolvidos ao cliente original sem alteração.
 */
public class RemoteRejectionException extends RuntimeException {

    private final int status;

    public RemoteRejectionException(int status, String detail) {
        super(detail);
        this.status = status;
    }

    public int status() {
        return status;
    }
}
