package pt.isep.sidis.aisafe.aircraft.query;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Component;
import pt.isep.sidis.aisafe.aircraft.query.ActivityDocuments.FlightActivity;
import pt.isep.sidis.aisafe.aircraft.query.ActivityDocuments.MaintenanceActivity;
import pt.isep.sidis.aisafe.aircraft.query.ActivityDocuments.RouteDocument;
import pt.isep.sidis.aisafe.messaging.ConditionalOnQuerySide;
import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.events.EventHandler;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

/**
 * Lado de leitura: projeções dos eventos do Flight Ops, do Maintenance e do Routes (idempotentes pela versão).
 * Como os unicorns dependem destes dados, cada evento invalida a cache deles.
 */
@Component
@ConditionalOnQuerySide
public class FleetActivityProjector implements EventHandler {

    private final MongoTemplate mongo;
    private final ObjectProvider<UnicornCache> unicorns;

    public FleetActivityProjector(MongoTemplate mongo, ObjectProvider<UnicornCache> unicorns) {
        this.mongo = mongo;
        this.unicorns = unicorns;
    }

    @Override
    public List<String> routingPatterns() {
        return List.of("flightops.flight.*", "maintenance.record.*", "routes.route.*");
    }

    @Override
    public void handle(EventEnvelope event) {
        JsonNode p = event.payload();
        long v = event.aggregateVersion();
        String type = event.eventType();
        if (type.startsWith("flightops.flight.")) {
            String id = p.get("id").asString();
            FlightActivity current = mongo.findById(id, FlightActivity.class);
            if (current == null || current.version() < v) {
                LocalDateTime departure = LocalDateTime.of(LocalDate.parse(p.get("date").asString()),
                        LocalTime.parse(p.get("time").asString()));
                long minutes = p.path("estimatedFlightTimeMinutes").asLong(0);
                mongo.save(new FlightActivity(id, p.get("aircraftRegistration").asString().toUpperCase(),
                        p.path("aircraftModel").asString(null), departure, departure.plusMinutes(minutes), minutes,
                        p.get("status").asString(), v));
            }
        } else if (type.startsWith("maintenance.record.")) {
            String id = event.aggregateId();
            MaintenanceActivity current = mongo.findById(id, MaintenanceActivity.class);
            if (current == null || current.version() < v) {
                String completion = p.path("completionDate").asString(null);
                mongo.save(new MaintenanceActivity(id, p.get("aircraftRegistration").asString().toUpperCase(),
                        p.get("status").asString(), completion == null ? null : LocalDate.parse(completion), v));
            }
        } else if (type.startsWith("routes.route.")) {
            String id = p.get("id").asString();
            RouteDocument current = mongo.findById(id, RouteDocument.class);
            if (current == null || current.version() < v) {
                mongo.save(new RouteDocument(id, p.get("originIata").asString(), p.get("destinationIata").asString(),
                        p.hasNonNull("distanceKm") ? p.get("distanceKm").asDouble() : null,
                        p.hasNonNull("estimatedFlightTimeMinutes") ? p.get("estimatedFlightTimeMinutes").asInt() : null,
                        p.hasNonNull("minimumRangeKm") ? p.get("minimumRangeKm").asDouble() : null,
                        p.hasNonNull("minimumCapacity") ? p.get("minimumCapacity").asInt() : null,
                        p.get("status").asString(), v));
            }
        }
        UnicornCache cache = unicorns.getIfAvailable();
        if (cache != null) cache.invalidate();
    }
}
