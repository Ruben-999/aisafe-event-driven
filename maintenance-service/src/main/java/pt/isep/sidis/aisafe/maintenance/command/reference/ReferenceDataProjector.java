package pt.isep.sidis.aisafe.maintenance.command.reference;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.maintenance.application.AircraftGateway;
import pt.isep.sidis.aisafe.maintenance.application.RemoteData.AircraftInfo;
import pt.isep.sidis.aisafe.maintenance.application.RemoteData.AircraftModelInfo;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.events.EventHandler;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Optional;

/**
 * Lado de escrita: cópia local das aeronaves e dos modelos do Aircraft (substitui os GETs síncronos do A1).
 * Os eventos levam o estado completo; só se aplica um evento com versão maior do que a guardada (idempotente e
 * tolerante a reordenação). É também a implementação do port {@link AircraftGateway}.
 */
@Component
@ConditionalOnCommandSide
public class ReferenceDataProjector implements EventHandler, AircraftGateway {

    private final AircraftRefRepository aircraft;
    private final ModelRefRepository models;

    public ReferenceDataProjector(AircraftRefRepository aircraft, ModelRefRepository models) {
        this.aircraft = aircraft;
        this.models = models;
    }

    @Override
    public List<String> routingPatterns() {
        return List.of("aircraft.aircraft.*", "aircraft.model.*");
    }

    @Override
    @Transactional
    public void handle(EventEnvelope event) {
        JsonNode p = event.payload();
        if (event.eventType().startsWith("aircraft.model.")) {
            String name = p.get("modelName").asString();
            long revision = p.path("revision").asLong(event.aggregateVersion());
            String manufacturer = p.path("manufacturer").asString(null);
            models.findById(name).ifPresentOrElse(
                    m -> { if (revision > m.getRevision()) m.update(manufacturer, revision); },
                    () -> models.save(new ModelRef(name, manufacturer, revision)));
        } else if (p.hasNonNull("modelName")) {
            String reg = p.get("registrationNumber").asString();
            String model = p.get("modelName").asString();
            String status = p.get("status").asString();
            long version = event.aggregateVersion();
            aircraft.findById(reg).ifPresentOrElse(
                    a -> { if (version > a.getSourceVersion()) a.update(model, status, version); },
                    () -> aircraft.save(new AircraftRef(reg, model, status, version)));
        }
    }

    @Override
    public Optional<AircraftInfo> findAircraft(String registration) {
        return aircraft.findById(registration.trim().toUpperCase())
                .map(a -> new AircraftInfo(a.getRegistration(), a.getModelName(), a.getStatus(), a.getSourceVersion()));
    }

    @Override
    public Optional<AircraftModelInfo> findAircraftModel(String modelName) {
        return models.findByModelNameIgnoreCase(modelName.trim())
                .map(m -> new AircraftModelInfo(m.getModelName(), m.getManufacturer()));
    }
}
