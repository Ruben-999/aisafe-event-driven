package pt.isep.sidis.aisafe.maintenance.query;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import pt.isep.sidis.aisafe.maintenance.application.RecordView;
import pt.isep.sidis.aisafe.maintenance.application.TemplateState;

import java.time.Instant;

/** Documentos MongoDB do lado de leitura do Maintenance (uma coleção por vista). */
public final class ReadModels {

    private ReadModels() {}

    /** Estado atual de cada registo ({@code record_view}). */
    @Document("record_view")
    public record RecordDocument(@Id String id, RecordView view) {}

    /** Um documento por evento de cada registo ({@code record_history}): auditoria e estado num instante passado. */
    @Document("record_history")
    public record HistoryDocument(@Id String eventId, @Indexed String recordId, String eventType, long version,
                                  Instant occurredAt, String producer, String correlationId, RecordView state) {}

    @Document("template_view")
    public record TemplateDocument(@Id String id, TemplateState template) {}

    /** Frota (cópia de {@code aircraft.aircraft.*}) para os alertas US222. */
    @Document("fleet_view")
    public record FleetDocument(@Id String registration, String modelName, String status, long version) {}

    /** Voos (cópia de {@code flightops.flight.*}) para as horas de voo dos alertas. */
    @Document("flight_view")
    public record FlightDocument(@Id String flightId, @Indexed String registration, long minutes, String status,
                                 long version) {}
}
