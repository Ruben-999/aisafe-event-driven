package pt.isep.sidis.aisafe.airports.command.reference;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.airports.application.AircraftModelDirectory;
import pt.isep.sidis.aisafe.airports.command.AirportEvents;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.events.EventHandler;
import tools.jackson.databind.JsonNode;

import java.util.List;

/**
 * Lado de escrita: mantém a cópia local dos modelos de aeronave a partir de {@code aircraft.model.*} e responde ao
 * port {@link AircraftModelDirectory}. No A1 a certificação (US106a) fazia um GET síncrono ao Aircraft; agora a
 * validação é local, sem depender de o Aircraft estar no ar.
 *
 * <p><b>Consistência eventual:</b> um modelo acabado de registar no Aircraft pode ainda não ter chegado aqui (ms);
 * nesse caso a certificação é recusada com 422 e pode ser repetida. Idempotente: o payload é o estado completo e só
 * se aplica se a revisão for maior do que a guardada.</p>
 */
@Component
@ConditionalOnCommandSide
public class AircraftModelReplicaProjector implements EventHandler, AircraftModelDirectory {

    private static final Logger log = LoggerFactory.getLogger(AircraftModelReplicaProjector.class);

    private final AircraftModelRefRepository models;

    public AircraftModelReplicaProjector(AircraftModelRefRepository models) {
        this.models = models;
    }

    @Override
    public List<String> routingPatterns() {
        return List.of(AirportEvents.AIRCRAFT_MODEL_EVENTS);
    }

    @Override
    @Transactional
    public void handle(EventEnvelope event) {
        JsonNode p = event.payload();
        String name = p.path("modelName").asString("").trim();
        String manufacturer = p.path("manufacturer").asString("").trim();
        if (name.isEmpty() || manufacturer.isEmpty()) {
            log.warn("Ignoring {} without modelName/manufacturer (event {})", event.eventType(), event.eventId());
            return;
        }
        long version = event.aggregateVersion();
        models.findById(name).ifPresentOrElse(
                m -> m.update(manufacturer, version),
                () -> models.save(new AircraftModelRef(name, manufacturer, version)));
    }

    @Override
    @Transactional(readOnly = true)
    public void requireModel(String modelName, String manufacturer) {
        AircraftModelRef model = models.findById(modelName == null ? "" : modelName.trim())
                .orElseThrow(() -> new IllegalStateException("Aircraft model '" + modelName
                        + "' is not registered in the Aircraft component (local copy from aircraft.model.* events)."));
        if (manufacturer != null && !model.getManufacturer().equalsIgnoreCase(manufacturer.trim())) {
            throw new IllegalStateException("Aircraft model '" + modelName + "' is made by " + model.getManufacturer()
                    + ", not " + manufacturer + ".");
        }
    }
}
