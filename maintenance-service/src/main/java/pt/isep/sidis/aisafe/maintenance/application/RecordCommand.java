package pt.isep.sidis.aisafe.maintenance.application;

/**
 * Alteração a um registo, em forma de dados (padrão Command): é o que se reencaminha para a réplica dona
 * ({@code POST /internal/maintenance-records/{id}/commands}), que o executa — no caso de COMPLETE, incluindo a Saga.
 */
public record RecordCommand(Type type, String component, String notes, Double cost, Integer actualDurationMinutes,
                            Long version) {

    public enum Type { CATEGORIZE, COMPLETE }

    public static RecordCommand categorize(String component, Long version) {
        return new RecordCommand(Type.CATEGORIZE, component, null, null, null, version);
    }

    public static RecordCommand complete(String notes, Double cost, Integer actualDurationMinutes, Long version) {
        return new RecordCommand(Type.COMPLETE, null, notes, cost, actualDurationMinutes, version);
    }
}
