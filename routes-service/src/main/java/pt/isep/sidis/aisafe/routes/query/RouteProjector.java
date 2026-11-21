package pt.isep.sidis.aisafe.routes.query;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Component;
import pt.isep.sidis.aisafe.messaging.ConditionalOnQuerySide;
import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.events.EventHandler;
import pt.isep.sidis.aisafe.routes.application.RouteEventPayload;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

/**
 * Lado de leitura: mantém a projeção {@code route_view} a partir dos eventos {@code routes.route.*} de <b>todas</b> as
 * instâncias, por isso qualquer instância responde a qualquer leitura (no A1 era fan-out para os pares).
 *
 * <p>Idempotente e tolerante à reordenação: o payload é o estado completo da rota e só se escreve se a versão do evento
 * for maior do que a guardada (Desenho §6.3).</p>
 */
@Component
@ConditionalOnQuerySide
public class RouteProjector implements EventHandler {

    private static final Logger log = LoggerFactory.getLogger(RouteProjector.class);

    private final MongoTemplate mongo;
    private final ObjectMapper json;

    public RouteProjector(MongoTemplate mongo, ObjectMapper json) {
        this.mongo = mongo;
        this.json = json;
    }

    @Override
    public List<String> routingPatterns() {
        return List.of("routes.route.*");
    }

    @Override
    public void handle(EventEnvelope event) {
        RouteEventPayload payload = json.treeToValue(event.payload(), RouteEventPayload.class);
        long version = event.aggregateVersion();
        RouteDocument current = mongo.findById(payload.id(), RouteDocument.class);
        if (current != null && current.version() != null && current.version() >= version) {
            log.debug("Ignoring stale/duplicate event for route {} (v{} <= v{})", payload.id(), version, current.version());
            return;
        }
        mongo.save(RouteDocument.of(payload));
    }
}
