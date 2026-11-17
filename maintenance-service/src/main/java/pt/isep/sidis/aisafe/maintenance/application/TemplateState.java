package pt.isep.sidis.aisafe.maintenance.application;

import org.springframework.hateoas.server.core.Relation;
import pt.isep.sidis.aisafe.maintenance.domain.MaintenanceInterval;
import pt.isep.sidis.aisafe.maintenance.domain.MaintenanceTemplate;
import pt.isep.sidis.aisafe.maintenance.domain.TemplateType;

import java.time.Instant;
import java.util.List;

/** Estado completo de um template, tal como é replicado entre réplicas e devolvido pela API. */
@Relation(collectionRelation = "templates", itemRelation = "template")
public record TemplateState(String id, String name, String type, Integer flightHours, Integer calendarDays,
                            List<String> checklist, List<String> applicableModels, Instant updatedAt,
                            String originReplica) {

    public static TemplateState of(MaintenanceTemplate t) {
        return new TemplateState(t.getId(), t.getName(), t.getType().name(), t.getInterval().flightHours(),
                t.getInterval().calendarDays(), t.getChecklist(), t.getApplicableModels(), t.getUpdatedAt(),
                t.getOriginReplica());
    }

    public MaintenanceTemplate toDomain() {
        return MaintenanceTemplate.fromReplica(name, TemplateType.parse(type),
                new MaintenanceInterval(flightHours, calendarDays), checklist, applicableModels, updatedAt, originReplica);
    }
}
