package pt.isep.sidis.aisafe.aircraft.command;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import pt.isep.sidis.aisafe.aircraft.application.AircraftModelService;
import pt.isep.sidis.aisafe.aircraft.application.AircraftModelState;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.events.EventHandler;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

/**
 * Lado de escrita: mantém a cópia dos modelos nesta instância a partir de {@code aircraft.model.*}, para que
 * qualquer dona de uma aeronave tenha o modelo localmente (no A1 era replicação REST + anti-entropia).
 */
@Component
@ConditionalOnCommandSide
public class ModelReplicaProjector implements EventHandler {

    private static final Logger log = LoggerFactory.getLogger(ModelReplicaProjector.class);

    private final AircraftModelService models;
    private final ObjectMapper json;

    public ModelReplicaProjector(AircraftModelService models, ObjectMapper json) {
        this.models = models;
        this.json = json;
    }

    @Override
    public List<String> routingPatterns() {
        return List.of("aircraft.model.*");
    }

    @Override
    public void handle(EventEnvelope event) {
        AircraftModelState state = json.treeToValue(event.payload(), AircraftModelState.class);
        if (models.applyReplica(state)) {
            log.info("Model '{}' rev {} replicated from {}", state.modelName(), state.revision(), event.producer());
        }
    }
}
