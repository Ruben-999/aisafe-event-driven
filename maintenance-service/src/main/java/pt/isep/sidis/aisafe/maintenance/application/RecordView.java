package pt.isep.sidis.aisafe.maintenance.application;

import org.springframework.hateoas.server.core.Relation;
import pt.isep.sidis.aisafe.maintenance.domain.CompletionNotes;
import pt.isep.sidis.aisafe.maintenance.domain.MaintenanceRecord;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Representação de um registo de manutenção, trocada entre réplicas (API interna) e usada nas respostas.
 * {@code homeReplica} mostra em que shard o registo está guardado.
 */
@Relation(collectionRelation = "maintenanceRecords", itemRelation = "maintenanceRecord")
public record RecordView(String id, String aircraftRegistration, String modelName, String templateId,
                         String description, LocalDate startDate, Integer expectedDurationMinutes, String component,
                         String status, LocalDate completionDate, String completionNotes, Double cost,
                         Integer actualDurationMinutes, Double aircraftFlightHoursAtCompletion,
                         String cancellationReason, Long version, String homeReplica, Instant createdAt) {

    public static RecordView of(MaintenanceRecord r) {
        CompletionNotes c = r.getCompletion();
        return new RecordView(r.getId(), r.getAircraftRegistration(), r.getModelName(), r.getTemplateId(),
                r.getDetails().description(), r.getDetails().startDate(), r.getDetails().expectedDurationMinutes(),
                r.getComponent().name(), r.getStatus().name(),
                c == null ? null : c.completionDate(), c == null ? null : c.notes(), c == null ? null : c.cost(),
                c == null ? null : c.actualDurationMinutes(), c == null ? null : c.aircraftFlightHoursAtCompletion(),
                r.getCancellationReason(), r.getVersion(), r.getHomeReplica(), r.getCreatedAt());
    }

    public boolean ongoing() { return "ONGOING".equals(status); }
    public boolean completed() { return "COMPLETED".equals(status); }
    public boolean cancelled() { return "CANCELLED".equals(status); }
}
