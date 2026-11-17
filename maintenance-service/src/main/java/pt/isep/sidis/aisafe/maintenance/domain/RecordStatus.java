package pt.isep.sidis.aisafe.maintenance.domain;

/**
 * Estado de um registo de manutenção. {@code CANCELLED} só existe no sistema distribuído: é o resultado da
 * <b>compensação</b> da Saga de criação, quando a aeronave não pôde ser posta em manutenção no Aircraft.
 */
public enum RecordStatus {
    /** Pedido feito; à espera de o Aircraft pôr a aeronave em manutenção (Saga). */
    REQUESTED, ONGOING, COMPLETED, CANCELLED;

    public static RecordStatus parse(String value) {
        try {
            return RecordStatus.valueOf(value == null ? "" : value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid status '" + value + "' (must be REQUESTED, ONGOING, COMPLETED or CANCELLED).");
        }
    }
}
