package pt.isep.sidis.aisafe.aircraft.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.aircraft.command.AircraftEvents;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftModel;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftModelAlreadyExistsException;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftModelNotFoundException;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftModelRepository;
import pt.isep.sidis.aisafe.aircraft.domain.Manufacturer;
import pt.isep.sidis.aisafe.aircraft.domain.ModelImage;
import pt.isep.sidis.aisafe.aircraft.domain.ModelSpecifications;
import pt.isep.sidis.aisafe.aircraft.infrastructure.InstanceProperties;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.events.EventPublisher;

import java.time.Clock;

/**
 * Lado de escrita dos modelos (US101/US202 registar, US201 especificações), na instância dona do nome do modelo.
 *
 * <p>Qualquer instância de escrita precisa dos modelos localmente (uma aeronave aponta para o seu modelo), por isso
 * os modelos estão <b>replicados</b> em todas as instâncias de escrita: a dona grava e publica
 * {@code aircraft.model.*}; as outras aplicam o evento ({@link #applyReplica}). Só a dona aceita comandos sobre um
 * modelo, por isso não há escritas concorrentes entre instâncias.</p>
 */
@Service
@ConditionalOnCommandSide
public class AircraftModelService {

    private final AircraftModelRepository repository;
    private final EventPublisher events;
    private final Clock clock;
    private final String instanceId;

    public AircraftModelService(AircraftModelRepository repository, EventPublisher events, Clock clock,
                                InstanceProperties instance) {
        this.repository = repository;
        this.events = events;
        this.clock = clock;
        this.instanceId = instance.id();
    }

    public record RegisterModel(String manufacturer, String modelName, Integer standardCapacity, Double fuelCapacity,
                                Double maximumRange, Double cruisingSpeed, String image) {}

    public record UpdateSpecifications(String modelName, Long expectedRevision, Integer standardCapacity,
                                       Double fuelCapacity, Double maximumRange, Double cruisingSpeed) {}

    /** US101/US202 — regista um modelo e publica {@code aircraft.model.registered}. */
    @Transactional
    public AircraftModelState register(RegisterModel cmd) {
        Manufacturer manufacturer = Manufacturer.fromName(cmd.manufacturer());
        ModelSpecifications specs = new ModelSpecifications(cmd.standardCapacity(), cmd.fuelCapacity(),
                cmd.maximumRange(), cmd.cruisingSpeed());
        ModelImage image = cmd.image() == null || cmd.image().isBlank() ? null : new ModelImage(cmd.image());
        if (cmd.modelName() == null || cmd.modelName().isBlank()) {
            throw new IllegalArgumentException("Model name is required.");
        }
        String name = cmd.modelName().trim();
        if (repository.existsById(name)) {
            throw new AircraftModelAlreadyExistsException(name);
        }
        AircraftModel model = AircraftModel.register(name, manufacturer, specs, image, clock.instant(), instanceId);
        AircraftModelState state = AircraftModelState.of(repository.save(model));
        events.publish(AircraftEvents.MODEL_REGISTERED, state.modelName(), state.revision(), state);
        return state;
    }

    /** US201 — atualiza as especificações (If-Match = revisão lida pelo cliente) e publica o evento. */
    @Transactional
    public AircraftModelState updateSpecifications(UpdateSpecifications cmd) {
        ModelSpecifications specs = new ModelSpecifications(cmd.standardCapacity(), cmd.fuelCapacity(),
                cmd.maximumRange(), cmd.cruisingSpeed());
        AircraftModel model = requireModel(cmd.modelName());
        model.updateSpecifications(specs, cmd.expectedRevision(), clock.instant(), instanceId);
        AircraftModelState state = AircraftModelState.of(repository.save(model));
        events.publish(AircraftEvents.MODEL_SPECS_UPDATED, state.modelName(), state.revision(), state);
        return state;
    }

    /**
     * Aplica um modelo publicado pela dona (cópia local). Idempotente: só substitui se a revisão for maior, por
     * isso a própria dona, que também recebe o evento, não faz nada.
     */
    @Transactional
    public boolean applyReplica(AircraftModelState state) {
        return repository.findById(state.modelName())
                .map(local -> {
                    if (local.getRevision() >= state.revision()) return false;
                    local.overwriteWith(state.toDomain());
                    repository.save(local);
                    return true;
                })
                .orElseGet(() -> {
                    repository.save(state.toDomain());
                    return true;
                });
    }

    /** Modelo como entidade local (para associar a uma aeronave). */
    public AircraftModel requireModel(String modelName) {
        if (modelName == null || modelName.isBlank()) {
            throw new IllegalArgumentException("Model name is required.");
        }
        return repository.findById(modelName.trim()).orElseThrow(() -> new AircraftModelNotFoundException(modelName));
    }
}
