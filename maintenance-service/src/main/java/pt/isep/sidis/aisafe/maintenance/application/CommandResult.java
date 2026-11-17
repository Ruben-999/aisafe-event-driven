package pt.isep.sidis.aisafe.maintenance.application;

/**
 * Resultado de um comando sobre um registo. {@code aircraftStatusAction} diz o que a Saga fez ao estado da aeronave no
 * Aircraft (ex.: SET_UNDER_MAINTENANCE, SET_AVAILABLE, KEPT_UNDER_MAINTENANCE) — vai no cabeçalho
 * {@code X-Aircraft-Status-Action} para se ver a Saga na demonstração.
 */
public record CommandResult(RecordView record, String aircraftStatusAction) {}
