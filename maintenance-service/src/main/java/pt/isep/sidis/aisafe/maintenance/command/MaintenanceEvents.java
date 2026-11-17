package pt.isep.sidis.aisafe.maintenance.command;

/** Routing keys dos eventos e tipos de comando do Maintenance — contrato em {@code docs/Eventos.md}. */
public final class MaintenanceEvents {

    /** {@code maintenance.record.<requested|started|cancelled|completed|categorized>}; payload = RecordView. */
    public static String record(String type) {
        return "maintenance.record." + type;
    }

    public static final String TEMPLATE_CREATED = "maintenance.template.created";

    public static final String CMD_OPEN = "maintenance.record.open";
    public static final String CMD_COMPLETE = "maintenance.record.complete";
    public static final String CMD_CATEGORIZE = "maintenance.record.categorize";
    public static final String CMD_CREATE_TEMPLATE = "maintenance.template.create";

    /** Respostas do Aircraft na Saga. */
    public static final String AIRCRAFT_MAINTENANCE_STARTED = "aircraft.aircraft.maintenance-started";
    public static final String AIRCRAFT_MAINTENANCE_REJECTED = "aircraft.aircraft.maintenance-rejected";

    private MaintenanceEvents() {}
}
