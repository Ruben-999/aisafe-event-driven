package pt.isep.sidis.aisafe.routes.query;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.stereotype.Component;
import pt.isep.sidis.aisafe.messaging.ConditionalOnQuerySide;
import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.events.EventHandler;
import pt.isep.sidis.aisafe.routes.application.AirportCatalog;
import pt.isep.sidis.aisafe.routes.command.RouteEvents;

import java.util.List;

/**
 * Lado de leitura: catálogo local dos aeroportos (coleção {@code airport_catalog}) a partir de
 * {@code airports.airport.*}, para as leituras US209/US216 saberem se um aeroporto existe sem perguntar ao Airports.
 * Idempotente pela versão do evento.
 */
@Component
@ConditionalOnQuerySide
public class AirportCatalogProjector implements EventHandler, AirportCatalog {

    @Document("airport_catalog")
    public record AirportEntry(@Id String iataCode, String status, long version) {}

    private final MongoTemplate mongo;

    public AirportCatalogProjector(MongoTemplate mongo) {
        this.mongo = mongo;
    }

    @Override
    public List<String> routingPatterns() {
        return List.of(RouteEvents.AIRPORT_EVENTS);
    }

    @Override
    public void handle(EventEnvelope event) {
        String iata = event.payload().path("iataCode").asString(event.aggregateId()).trim().toUpperCase();
        long version = event.aggregateVersion();
        AirportEntry current = mongo.findById(iata, AirportEntry.class);
        if (current != null && current.version() >= version) return;
        mongo.save(new AirportEntry(iata, event.payload().path("status").asString(""), version));
    }

    @Override
    public boolean exists(String iataCode) {
        return mongo.findById(iataCode.trim().toUpperCase(), AirportEntry.class) != null;
    }
}
