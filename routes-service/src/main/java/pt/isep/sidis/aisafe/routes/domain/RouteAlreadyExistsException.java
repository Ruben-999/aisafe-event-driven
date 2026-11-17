package pt.isep.sidis.aisafe.routes.domain;

/** Já existe uma rota com a mesma origem e destino (neste shard ou no de um par) — 409. */
public class RouteAlreadyExistsException extends RuntimeException {
    public RouteAlreadyExistsException(String origin, String destination, String where) {
        super("A route from " + origin + " to " + destination + " already exists (" + where + ").");
    }
}
