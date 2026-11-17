package pt.isep.sidis.aisafe.routes.domain;

/** A rota já está no estado pedido (ex.: desativar uma rota inativa) — 409. */
public class RouteStateConflictException extends RuntimeException {
    public RouteStateConflictException(String message) {
        super(message);
    }
}
