package pt.isep.sidis.aisafe.aircraft.query;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;
import pt.isep.sidis.aisafe.aircraft.application.AircraftModelState;
import pt.isep.sidis.aisafe.aircraft.application.AircraftView;
import pt.isep.sidis.aisafe.messaging.ConditionalOnQuerySide;
import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.events.EventHandler;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

/**
 * Lado de leitura: mantém as projeções {@code aircraft_view} e {@code model_view} a partir dos eventos
 * {@code aircraft.*} de <b>todas</b> as instâncias (cada instância tem a sua fila e recebe tudo).
 *
 * <p>Idempotente e tolerante à reordenação: o payload é o estado completo do agregado e só se escreve se a versão
 * do evento for maior do que a guardada. Um evento repetido ou atrasado não faz a projeção recuar.</p>
 */
@Component
@ConditionalOnQuerySide
public class AircraftProjector implements EventHandler {

    private static final Logger log = LoggerFactory.getLogger(AircraftProjector.class);

    private final MongoTemplate mongo;
    private final ObjectMapper json;

    public AircraftProjector(MongoTemplate mongo, ObjectMapper json) {
        this.mongo = mongo;
        this.json = json;
    }

    @Override
    public List<String> routingPatterns() {
        return List.of("aircraft.aircraft.*", "aircraft.model.*");
    }

    @Override
    public void handle(EventEnvelope event) {
        if (event.eventType().startsWith("aircraft.model.")) {
            projectModel(json.treeToValue(event.payload(), AircraftModelState.class));
        } else if (event.payload().hasNonNull("modelName")) { // ex.: maintenance-rejected de uma aeronave desconhecida não traz estado
            projectAircraft(json.treeToValue(event.payload(), AircraftView.class), event.aggregateVersion());
        }
    }

    private void projectAircraft(AircraftView view, long version) {
        AircraftDocument current = mongo.findById(view.registrationNumber(), AircraftDocument.class);
        if (current != null && current.version() != null && current.version() >= version) {
            log.debug("Ignoring stale/duplicate event for {} (v{} ≤ v{})", view.registrationNumber(), version, current.version());
            return;
        }
        mongo.save(AircraftDocument.of(view));
    }

    private void projectModel(AircraftModelState state) {
        ModelDocument current = mongo.findById(state.modelName(), ModelDocument.class);
        if (current != null && current.revision() >= state.revision()) {
            return;
        }
        mongo.save(ModelDocument.of(state));
        // Desnormalização: as aeronaves deste modelo mostram o alcance e o fabricante atuais.
        mongo.updateMulti(Query.query(Criteria.where("modelName").is(state.modelName())),
                new Update().set("maximumRange", state.maximumRange()).set("manufacturer", state.manufacturer()),
                AircraftDocument.class);
    }
}
