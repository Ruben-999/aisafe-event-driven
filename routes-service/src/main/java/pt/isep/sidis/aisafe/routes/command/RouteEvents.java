package pt.isep.sidis.aisafe.routes.command;

/**
 * Tipos (= routing keys) dos eventos e comandos do Routes — contrato em {@code docs/Eventos.md}.
 * Payload dos eventos: o estado completo da rota depois da alteração ({@code RouteEventPayload}).
 */
public final class RouteEvents {

    public static final String ROUTE_CREATED = "routes.route.created";
    public static final String ROUTE_UPDATED = "routes.route.updated";

    public static final String CMD_CREATE = "routes.route.create";
    public static final String CMD_UPDATE = "routes.route.update";

    /** Eventos de outros serviços que o Routes consome (cópias locais, Desenho §6.4). */
    public static final String AIRPORT_EVENTS = "airports.airport.*";
    public static final String FLIGHT_EVENTS = "flightops.flight.*";

    private RouteEvents() {}
}
