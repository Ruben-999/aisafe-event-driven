package pt.isep.sidis.aisafe.maintenance.query;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Component;
import pt.isep.sidis.aisafe.maintenance.application.RecordView;
import pt.isep.sidis.aisafe.maintenance.application.TemplateState;
import pt.isep.sidis.aisafe.maintenance.query.ReadModels.FleetDocument;
import pt.isep.sidis.aisafe.maintenance.query.ReadModels.FlightDocument;
import pt.isep.sidis.aisafe.maintenance.query.ReadModels.HistoryDocument;
import pt.isep.sidis.aisafe.maintenance.query.ReadModels.RecordDocument;
import pt.isep.sidis.aisafe.maintenance.query.ReadModels.TemplateDocument;
import pt.isep.sidis.aisafe.messaging.ConditionalOnQuerySide;
import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.events.EventHandler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

/**
 * Lado de leitura: mantém as projeções do Maintenance a partir dos eventos de <b>todas</b> as instâncias.
 * Idempotente pela versão (só avança). Cada evento de registo também entra no histórico, o que permite responder
 * "qual era o estado deste registo no instante T". Qualquer evento que mexa nos alertas invalida a cache (Redis).
 */
@Component
@ConditionalOnQuerySide
public class MaintenanceProjector implements EventHandler {

    private final MongoTemplate mongo;
    private final ObjectMapper json;
    private final ObjectProvider<AlertCache> alerts;

    public MaintenanceProjector(MongoTemplate mongo, ObjectMapper json, ObjectProvider<AlertCache> alerts) {
        this.mongo = mongo;
        this.json = json;
        this.alerts = alerts;
    }

    @Override
    public List<String> routingPatterns() {
        return List.of("maintenance.record.*", "maintenance.template.*", "aircraft.aircraft.*", "flightops.flight.*");
    }

    @Override
    public void handle(EventEnvelope event) {
        String type = event.eventType();
        if (type.startsWith("maintenance.record.")) {
            RecordView view = json.treeToValue(event.payload(), RecordView.class);
            if (mongo.findById(event.eventId(), HistoryDocument.class) == null) {
                mongo.save(new HistoryDocument(event.eventId(), view.id(), type.substring("maintenance.record.".length()),
                        event.aggregateVersion(), event.occurredAt(), event.producer(), event.correlationId(), view));
            }
            RecordDocument current = mongo.findById(view.id(), RecordDocument.class);
            if (current == null || current.view().version() < event.aggregateVersion()) {
                mongo.save(new RecordDocument(view.id(), view));
            }
        } else if (type.startsWith("maintenance.template.")) {
            TemplateState t = json.treeToValue(event.payload(), TemplateState.class);
            mongo.save(new TemplateDocument(t.id(), t));
        } else if (type.startsWith("aircraft.aircraft.") && event.payload().hasNonNull("modelName")) {
            JsonNode p = event.payload();
            String reg = p.get("registrationNumber").asString();
            FleetDocument current = mongo.findById(reg, FleetDocument.class);
            if (current == null || current.version() < event.aggregateVersion()) {
                mongo.save(new FleetDocument(reg, p.get("modelName").asString(), p.get("status").asString(),
                        event.aggregateVersion()));
            }
        } else if (type.startsWith("flightops.flight.")) {
            JsonNode p = event.payload();
            String id = p.get("id").asString();
            FlightDocument current = mongo.findById(id, FlightDocument.class);
            if (current == null || current.version() < event.aggregateVersion()) {
                mongo.save(new FlightDocument(id, p.get("aircraftRegistration").asString().toUpperCase(),
                        p.path("estimatedFlightTimeMinutes").asLong(0), p.get("status").asString(), event.aggregateVersion()));
            }
        }
        AlertCache cache = alerts.getIfAvailable();
        if (cache != null) cache.invalidate();
    }
}
