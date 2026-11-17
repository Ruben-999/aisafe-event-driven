package pt.isep.sidis.aisafe.flightops.command;

/** Routing keys e tipos de comando do Flight Ops — contrato em {@code docs/Eventos.md}. Payload = FlightView. */
public final class FlightEvents {

    public static final String SCHEDULED = "flightops.flight.scheduled";
    public static final String STATUS_CHANGED = "flightops.flight.status-changed";

    public static final String CMD_SCHEDULE = "flightops.flight.schedule";
    public static final String CMD_CHANGE_STATUS = "flightops.flight.change-status";

    private FlightEvents() {}
}
