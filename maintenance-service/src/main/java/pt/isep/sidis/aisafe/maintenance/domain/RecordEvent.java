package pt.isep.sidis.aisafe.maintenance.domain;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Eventos de domínio do registo de manutenção — a <b>fonte de verdade</b> do agregado (Event Sourcing, Desenho §6.5).
 * O estado atual de um registo é o resultado de aplicar estes eventos por ordem; nada é atualizado no lugar.
 * São imutáveis e ficam para sempre no event store: dão a auditoria completa (requisito real na aviação) e permitem
 * saber o estado em qualquer instante passado.
 */
public sealed interface RecordEvent {

    String recordId();

    Instant at();

    /** US115a — pedido de manutenção (início da Saga). */
    record MaintenanceRequested(String recordId, String aircraftRegistration, String modelName, String templateId,
                                String description, LocalDate startDate, Integer expectedDurationMinutes,
                                ComponentCategory component, String ownerInstance, Instant at) implements RecordEvent {}

    /** O Aircraft pôs a aeronave em manutenção: o registo passa a ONGOING. */
    record MaintenanceStarted(String recordId, Instant at) implements RecordEvent {}

    /** Compensação da Saga: o Aircraft recusou ou não respondeu a tempo. */
    record MaintenanceCancelled(String recordId, String reason, Instant at) implements RecordEvent {}

    /** US119 — manutenção concluída. */
    record MaintenanceCompleted(String recordId, LocalDate completionDate, String notes, Double cost,
                                Integer actualDurationMinutes, Double flightHoursAtCompletion, Instant at) implements RecordEvent {}

    /** US217 — componente (re)classificado. */
    record ComponentCategorized(String recordId, ComponentCategory component, Instant at) implements RecordEvent {}

    /** Nome curto do tipo (coluna {@code event_type} do event store e sufixo da routing key). */
    static String typeOf(RecordEvent e) {
        return switch (e) {
            case MaintenanceRequested r -> "requested";
            case MaintenanceStarted s -> "started";
            case MaintenanceCancelled c -> "cancelled";
            case MaintenanceCompleted c -> "completed";
            case ComponentCategorized c -> "categorized";
        };
    }

    static Class<? extends RecordEvent> classOf(String type) {
        return switch (type) {
            case "requested" -> MaintenanceRequested.class;
            case "started" -> MaintenanceStarted.class;
            case "cancelled" -> MaintenanceCancelled.class;
            case "completed" -> MaintenanceCompleted.class;
            case "categorized" -> ComponentCategorized.class;
            default -> throw new IllegalArgumentException("Unknown maintenance event type " + type);
        };
    }
}
