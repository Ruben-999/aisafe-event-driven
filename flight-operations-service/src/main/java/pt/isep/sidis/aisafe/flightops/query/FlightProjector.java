package pt.isep.sidis.aisafe.flightops.query;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.stereotype.Component;
import pt.isep.sidis.aisafe.flightops.application.FlightView;
import pt.isep.sidis.aisafe.messaging.ConditionalOnQuerySide;
import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.events.EventHandler;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

/**
 * Lado de leitura do Flight Ops ({@code flightops-qry}): projeção {@code flight_view} em MongoDB, com os voos de
 * <b>todas</b> as instâncias de escrita. Idempotente pela versão do voo.
 */
@Component
@ConditionalOnQuerySide
public class FlightProjector implements EventHandler {

    /** Documento da projeção: a vista do voo + campos indexáveis para as consultas. */
    @Document("flight_view")
    public record FlightDocument(@Id String id, String aircraftRegistration, String routeId, String status, FlightView view) {}

    private final MongoTemplate mongo;
    private final ObjectMapper json;

    public FlightProjector(MongoTemplate mongo, ObjectMapper json) {
        this.mongo = mongo;
        this.json = json;
    }

    @Override
    public List<String> routingPatterns() {
        return List.of("flightops.flight.*");
    }

    @Override
    public void handle(EventEnvelope event) {
        FlightView view = json.treeToValue(event.payload(), FlightView.class);
        FlightDocument current = mongo.findById(view.id(), FlightDocument.class);
        if (current != null && current.view().version() != null && current.view().version() >= event.aggregateVersion()) {
            return;
        }
        mongo.save(new FlightDocument(view.id(), view.aircraftRegistration(), view.routeId(), view.status(), view));
    }
}
