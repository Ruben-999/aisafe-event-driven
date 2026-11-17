package pt.isep.sidis.aisafe.aircraft.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftModel;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftModelAlreadyExistsException;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftModelNotFoundException;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftModelRepository;
import pt.isep.sidis.aisafe.aircraft.domain.Manufacturer;
import pt.isep.sidis.aisafe.aircraft.domain.ModelImage;
import pt.isep.sidis.aisafe.aircraft.domain.ModelSpecifications;
import pt.isep.sidis.aisafe.aircraft.infrastructure.InstanceProperties;

import java.time.Clock;
import java.util.List;

/**
 * Casos de uso dos modelos de aeronave (US101, US201, US202).
 *
 * Fase 0 do A2: só os modelos desta instância. Na versão CQRS os modelos são escritos pela instância dona (hash
 * do nome) e replicados para todas as instâncias de escrita pelos eventos {@code aircraft.model.*}, porque qualquer
 * dona de uma aeronave precisa do modelo localmente.
 */
@Service
public class AircraftModelService {

    private final AircraftModelRepository repository;
    private final Clock clock;
    private final String replicaId;

    public AircraftModelService(AircraftModelRepository repository, Clock clock, InstanceProperties replica) {
        this.repository = repository;
        this.clock = clock;
        this.replicaId = replica.id();
    }

    public record RegisterModel(String manufacturer, String modelName, Integer standardCapacity, Double fuelCapacity,
                                Double maximumRange, Double cruisingSpeed, String image) {}

    /** US101/US202 — regista um modelo. */
    @Transactional
    public AircraftModelState register(RegisterModel cmd) {
        // Validação primeiro (400 antes de qualquer pedido na rede).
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
        AircraftModel model = AircraftModel.register(name, manufacturer, specs, image, clock.instant(), replicaId);
        return AircraftModelState.of(repository.save(model));
    }

    /** Consulta de um modelo. */
    @Transactional(readOnly = true)
    public Aggregated<AircraftModelState> find(String modelName) {
        return Aggregated.local(AircraftModelState.of(requireModel(modelName)), replicaId);
    }

    /** Lista de modelos, por nome. */
    @Transactional(readOnly = true)
    public Aggregated<List<AircraftModelState>> list() {
        return Aggregated.local(repository.findAllByOrderByModelNameAsc().stream().map(AircraftModelState::of).toList(),
                replicaId);
    }

    /** US201 — atualiza as especificações (If-Match = revisão lida pelo cliente). */
    @Transactional
    public AircraftModelState updateSpecifications(String modelName, Long expectedRevision, Integer standardCapacity,
                                                   Double fuelCapacity, Double maximumRange, Double cruisingSpeed) {
        ModelSpecifications specs = new ModelSpecifications(standardCapacity, fuelCapacity, maximumRange, cruisingSpeed);
        AircraftModel model = requireModel(modelName);
        model.updateSpecifications(specs, expectedRevision, clock.instant(), replicaId);
        return AircraftModelState.of(repository.save(model));
    }

    /** Modelo como entidade local (para associar a uma aeronave). */
    public AircraftModel requireModel(String modelName) {
        if (modelName == null || modelName.isBlank()) {
            throw new IllegalArgumentException("Model name is required.");
        }
        return repository.findById(modelName.trim()).orElseThrow(() -> new AircraftModelNotFoundException(modelName));
    }
}
