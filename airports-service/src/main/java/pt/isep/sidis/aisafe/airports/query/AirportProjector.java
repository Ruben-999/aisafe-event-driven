package pt.isep.sidis.aisafe.airports.query;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Component;
import pt.isep.sidis.aisafe.airports.application.AirportView;
import pt.isep.sidis.aisafe.messaging.ConditionalOnQuerySide;
import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.events.EventHandler;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

/**
 * Lado de leitura: mantém a projeção {@code airport_view} a partir dos eventos {@code airports.airport.*} de
 * <b>todas</b> as instâncias (cada instância tem a sua fila e recebe tudo), por isso qualquer instância responde a
 * qualquer leitura — acabou o fan-out de leituras do A1.
 *
 * <p>Idempotente e tolerante à reordenação: o payload é o estado completo do aeroporto e só se escreve se a versão do
 * evento for maior do que a guardada. Um evento repetido ou atrasado não faz a projeção recuar (Desenho §6.3).</p>
 */
@Component
@ConditionalOnQuerySide
public class AirportProjector implements EventHandler {

    private static final Logger log = LoggerFactory.getLogger(AirportProjector.class);

    private final MongoTemplate mongo;
    private final ObjectMapper json;

    public AirportProjector(MongoTemplate mongo, ObjectMapper json) {
        this.mongo = mongo;
        this.json = json;
    }

    @Override
    public List<String> routingPatterns() {
        return List.of("airports.airport.*");
    }

    @Override
    public void handle(EventEnvelope event) {
        AirportView view = json.treeToValue(event.payload(), AirportView.class);
        long version = event.aggregateVersion();
        AirportDocument current = mongo.findById(view.iataCode(), AirportDocument.class);
        if (current != null && current.version() != null && current.version() >= version) {
            log.debug("Ignoring stale/duplicate event for {} (v{} <= v{})", view.iataCode(), version, current.version());
            return;
        }
        mongo.save(AirportDocument.of(view));
        log.debug("Projected {} v{} ({}) from {}", view.iataCode(), version,
                event.payload().path("change").asString(""), event.producer());
    }
}
