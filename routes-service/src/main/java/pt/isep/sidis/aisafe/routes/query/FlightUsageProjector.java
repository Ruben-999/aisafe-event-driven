package pt.isep.sidis.aisafe.routes.query;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.stereotype.Component;
import pt.isep.sidis.aisafe.messaging.ConditionalOnQuerySide;
import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.events.EventHandler;
import pt.isep.sidis.aisafe.routes.application.FlightUsageDirectory;
import pt.isep.sidis.aisafe.routes.application.RouteFlightCount;
import pt.isep.sidis.aisafe.routes.command.RouteEvents;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Lado de leitura: um documento por voo agendado (coleção {@code flight_usage}) a partir de {@code flightops.flight.*},
 * e o port {@link FlightUsageDirectory} da popularidade das rotas (US214). No A1 o Routes pedia
 * {@code GET stats/by-route} ao Flight Ops e, com ele em baixo, a ordenação por popularidade dava 503; agora conta
 * localmente. Voos cancelados não contam (a mesma regra do A1). Idempotente pela versão do evento.
 */
@Component
@ConditionalOnQuerySide
public class FlightUsageProjector implements EventHandler, FlightUsageDirectory {

    @Document("flight_usage")
    public record FlightEntry(@Id String flightId, String routeId, String status, long version) {}

    private final MongoTemplate mongo;

    public FlightUsageProjector(MongoTemplate mongo) {
        this.mongo = mongo;
    }

    @Override
    public List<String> routingPatterns() {
        return List.of(RouteEvents.FLIGHT_EVENTS);
    }

    @Override
    public void handle(EventEnvelope event) {
        JsonNode p = event.payload();
        String flightId = p.path("id").asString(event.aggregateId());
        String routeId = p.path("routeId").asString("");
        if (routeId.isEmpty()) return;
        long version = event.aggregateVersion();
        FlightEntry current = mongo.findById(flightId, FlightEntry.class);
        if (current != null && current.version() >= version) return;
        mongo.save(new FlightEntry(flightId, routeId, p.path("status").asString(""), version));
    }

    @Override
    public List<RouteFlightCount> flightsByRoute() {
        Map<String, Long> counts = new TreeMap<>();
        for (FlightEntry f : mongo.findAll(FlightEntry.class)) {
            if (!f.status().toUpperCase().startsWith("CANCEL")) counts.merge(f.routeId(), 1L, Long::sum);
        }
        return counts.entrySet().stream().map(e -> new RouteFlightCount(e.getKey(), e.getValue())).toList();
    }
}
