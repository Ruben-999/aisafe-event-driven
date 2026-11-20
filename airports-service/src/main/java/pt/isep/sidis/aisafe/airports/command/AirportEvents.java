package pt.isep.sidis.aisafe.airports.command;

/**
 * Tipos (= routing keys) dos eventos e comandos do Airports — contrato em {@code docs/Eventos.md}.
 * Payload dos eventos: o estado completo do aeroporto depois da alteração ({@code AirportView}) mais o campo
 * {@code change} (o que mudou: REGISTER, CHANGE_STATUS, CERTIFY_MODEL, ADD_FACILITY, ADD_PHOTO, UPDATE_DETAILS).
 */
public final class AirportEvents {

    public static final String AIRPORT_REGISTERED = "airports.airport.registered";
    public static final String AIRPORT_UPDATED = "airports.airport.updated";

    public static final String CMD_REGISTER = "airports.airport.register";
    public static final String CMD_CHANGE = "airports.airport.change";

    /** Eventos de outros serviços que o Airports consome (cópias locais, Desenho §6.4). */
    public static final String AIRCRAFT_MODEL_EVENTS = "aircraft.model.*";
    public static final String ROUTE_EVENTS = "routes.route.*";

    private AirportEvents() {}
}
