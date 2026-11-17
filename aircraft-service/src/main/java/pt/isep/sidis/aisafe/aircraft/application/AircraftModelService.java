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
import pt.isep.sidis.aisafe.aircraft.infrastructure.peers.PeerClient;
import pt.isep.sidis.aisafe.aircraft.infrastructure.peers.PeerFanOut;
import pt.isep.sidis.aisafe.aircraft.infrastructure.peers.ReplicaProperties;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Casos de uso dos modelos de aeronave (US101, US201, US202).
 *
 * Os modelos estão replicados em todas as réplicas, por isso normalmente a leitura é local. Os pares só são
 * consultados quando o modelo ainda não chegou a esta réplica (propagação em curso ou falhada); nesse caso o
 * estado obtido é guardado localmente (<i>read repair</i>), sem esperar pela anti-entropia.
 */
@Service
public class AircraftModelService {

    private final AircraftModelRepository repository;
    private final ModelReplicationService replication;
    private final PeerClient peerClient;
    private final PeerFanOut fanOut;
    private final Clock clock;
    private final String replicaId;

    public AircraftModelService(AircraftModelRepository repository, ModelReplicationService replication,
                                PeerClient peerClient, PeerFanOut fanOut, Clock clock, ReplicaProperties replica) {
        this.repository = repository;
        this.replication = replication;
        this.peerClient = peerClient;
        this.fanOut = fanOut;
        this.clock = clock;
        this.replicaId = replica.id();
    }

    public record RegisterModel(String manufacturer, String modelName, Integer standardCapacity, Double fuelCapacity,
                                Double maximumRange, Double cruisingSpeed, String image) {}

    /**
     * US101/US202 — regista um modelo e propaga-o às outras réplicas.
     * Sem transação à volta: não se segura uma ligação à BD enquanto se espera pelos pares.
     */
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
        // Pode ter sido criado noutra réplica há instantes e ainda não ter chegado aqui.
        var remote = fanOut.askAll("model uniqueness", p -> peerClient.findModel(p, name).orElse(null));
        if (!remote.responses().isEmpty()) {
            remote.responses().values().forEach(replication::apply); // read repair
            throw new AircraftModelAlreadyExistsException(name);
        }

        AircraftModel model = AircraftModel.register(name, manufacturer, specs, image, clock.instant(), replicaId);
        AircraftModelState state = AircraftModelState.of(repository.save(model));
        replication.propagate(state);
        return state;
    }

    /** Consulta de um modelo: local, ou pedido aos pares se ainda não tiver chegado a esta réplica. */
    public Aggregated<AircraftModelState> find(String modelName) {
        var local = repository.findById(modelName.trim());
        if (local.isPresent()) {
            return Aggregated.local(AircraftModelState.of(local.get()), replicaId);
        }
        var remote = fanOut.askAll("find model", p -> peerClient.findModel(p, modelName.trim()).orElse(null));
        AircraftModelState newest = null;
        String servedBy = null;
        for (var e : remote.responses().entrySet()) {
            if (newest == null || e.getValue().newerThan(newest)) {
                newest = e.getValue();
                servedBy = e.getKey();
            }
        }
        if (newest == null) {
            throw new AircraftModelNotFoundException(modelName);
        }
        replication.apply(newest); // read repair
        return new Aggregated<>(newest, remote.unavailable(), servedBy);
    }

    /** Lista de modelos: local ∪ pares (fica a versão mais recente de cada um). */
    public Aggregated<List<AircraftModelState>> list() {
        Map<String, AircraftModelState> merged = new TreeMap<>();
        repository.findAllByOrderByModelNameAsc().forEach(m -> merged.put(m.getModelName(), AircraftModelState.of(m)));
        var remote = fanOut.askAll("list models", peerClient::fetchModels);
        for (List<AircraftModelState> peerModels : remote.responses().values()) {
            for (AircraftModelState s : peerModels) {
                AircraftModelState current = merged.get(s.modelName());
                if (current == null || s.newerThan(current)) {
                    merged.put(s.modelName(), s);
                    replication.apply(s); // read repair
                }
            }
        }
        return new Aggregated<>(new ArrayList<>(merged.values()), remote.unavailable(), replicaId);
    }

    /** US201 — atualiza as especificações (If-Match = revisão lida pelo cliente) e propaga. */
    @Transactional
    public AircraftModelState updateSpecifications(String modelName, Long expectedRevision, Integer standardCapacity,
                                                   Double fuelCapacity, Double maximumRange, Double cruisingSpeed) {
        ModelSpecifications specs = new ModelSpecifications(standardCapacity, fuelCapacity, maximumRange, cruisingSpeed);
        AircraftModel model = requireModel(modelName);
        model.updateSpecifications(specs, expectedRevision, clock.instant(), replicaId);
        AircraftModelState state = AircraftModelState.of(repository.save(model));
        replication.propagate(state);
        return state;
    }

    /** Modelo como entidade local (para associar a uma aeronave). Faz read repair se for preciso. */
    public AircraftModel requireModel(String modelName) {
        if (modelName == null || modelName.isBlank()) {
            throw new IllegalArgumentException("Model name is required.");
        }
        return repository.findById(modelName.trim()).orElseGet(() -> {
            find(modelName); // lança 404 se nenhuma réplica o tiver; senão guarda-o localmente
            return repository.findById(modelName.trim()).orElseThrow(() -> new AircraftModelNotFoundException(modelName));
        });
    }
}
