package pt.isep.sidis.aisafe.aircraft.command;

/**
 * Tipos (= routing keys) dos eventos e comandos do Aircraft — contrato em {@code docs/Eventos.md}.
 * Payload dos eventos de aeronave: {@code AircraftView}; dos eventos de modelo: {@code AircraftModelState}
 * (estado completo do agregado depois da alteração).
 */
public final class AircraftEvents {

    public static final String MODEL_REGISTERED = "aircraft.model.registered";
    public static final String MODEL_SPECS_UPDATED = "aircraft.model.specs-updated";
    public static final String AIRCRAFT_REGISTERED = "aircraft.aircraft.registered";
    public static final String AIRCRAFT_STATUS_CHANGED = "aircraft.aircraft.status-changed";

    /** Saga com o Maintenance (payload = estado da aeronave + maintenanceRecordId [+ reason]). */
    public static final String MAINTENANCE_STARTED = "aircraft.aircraft.maintenance-started";
    public static final String MAINTENANCE_REJECTED = "aircraft.aircraft.maintenance-rejected";
    public static final String MAINTENANCE_RELEASED = "aircraft.aircraft.released";

    public static final String CMD_REGISTER_AIRCRAFT = "aircraft.aircraft.register";
    public static final String CMD_CHANGE_STATUS = "aircraft.aircraft.change-status";
    public static final String CMD_REGISTER_MODEL = "aircraft.model.register";
    public static final String CMD_UPDATE_SPECS = "aircraft.model.update-specs";

    private AircraftEvents() {}
}
