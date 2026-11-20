package pt.isep.sidis.aisafe.airports.query;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Component;
import pt.isep.sidis.aisafe.airports.application.RouteCountDirectory;
import pt.isep.sidis.aisafe.airports.command.AirportEvents;
import pt.isep.sidis.aisafe.messaging.ConditionalOnQuerySide;
import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.events.EventHandler;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Lado de leitura: cópia local das rotas ({@code route_ref}) a partir de {@code routes.route.*}, e o port
 * {@link RouteCountDirectory} da estatística US210. No A1 o Airports pedia {@code GET /api/routes/stats/by-airport}
 * ao Routes na hora; agora conta localmente, por isso o relatório funciona mesmo com o Routes em baixo (com os dados
 * da última vez que os eventos chegaram — consistência eventual).
 *
 * <p>Conta todas as rotas em que o aeroporto aparece como origem ou destino (a mesma regra do A1). Idempotente: só
 * aplica eventos com versão maior do que a guardada.</p>
 */
@Component
@ConditionalOnQuerySide
public class RouteCountProjector implements EventHandler, RouteCountDirectory {

    private static final Logger log = LoggerFactory.getLogger(RouteCountProjector.class);

    private final MongoTemplate mongo;

    public RouteCountProjector(MongoTemplate mongo) {
        this.mongo = mongo;
    }

    @Override
    public List<String> routingPatterns() {
        return List.of(AirportEvents.ROUTE_EVENTS);
    }

    @Override
    public void handle(EventEnvelope event) {
        JsonNode p = event.payload();
        String id = p.path("id").asString("");
        if (id.isEmpty()) {
            id = event.aggregateId();
        }
        long version = event.aggregateVersion();
        RouteRefDocument current = mongo.findById(id, RouteRefDocument.class);
        if (current != null && current.version() >= version) {
            return;
        }
        mongo.save(new RouteRefDocument(id, upper(p.path("originIata").asString("")),
                upper(p.path("destinationIata").asString("")), p.path("status").asString(""), version));
        log.debug("Route {} v{} projected for US210", id, version);
    }

    @Override
    public Map<String, Long> routeCountsByAirport() {
        Map<String, Long> counts = new TreeMap<>();
        for (RouteRefDocument r : mongo.findAll(RouteRefDocument.class)) {
            if (!r.originIata().isEmpty()) counts.merge(r.originIata(), 1L, Long::sum);
            if (!r.destinationIata().isEmpty()) counts.merge(r.destinationIata(), 1L, Long::sum);
        }
        return counts;
    }

    private static String upper(String s) {
        return s == null ? "" : s.trim().toUpperCase();
    }
}
