package pt.isep.sidis.aisafe.aircraft.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import pt.isep.sidis.aisafe.aircraft.domain.Aircraft;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftAlreadyExistsException;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftModel;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftNotFoundException;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftRepository;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftStatus;
import pt.isep.sidis.aisafe.aircraft.domain.ManufacturingDate;
import pt.isep.sidis.aisafe.aircraft.domain.RegistrationNumber;
import pt.isep.sidis.aisafe.aircraft.domain.SeatingCapacity;
import pt.isep.sidis.aisafe.aircraft.infrastructure.peers.PeerClient;
import pt.isep.sidis.aisafe.aircraft.infrastructure.peers.PeerFanOut;
import pt.isep.sidis.aisafe.aircraft.infrastructure.peers.ReplicaProperties;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Optional;

/**
 * Escritas de aeronaves (US102, US105) num sistema particionado:
 * <ul>
 *   <li><b>Registo</b> — a aeronave fica na réplica que recebe o pedido. Antes de criar, verifica-se nos pares
 *       que a matrícula não existe noutro shard. Se um par não responder, a criação é aceite na mesma
 *       (prioridade à disponibilidade, AP) e a resposta indica que a verificação foi parcial.</li>
 *   <li><b>Alteração de estado</b> — só a réplica dona altera o registo. Se o pedido chegar a outra réplica,
 *       é reencaminhado para a dona (o cliente não precisa de saber onde está cada aeronave).</li>
 * </ul>
 */
@Service
public class AircraftCommandService {

    private static final Logger log = LoggerFactory.getLogger(AircraftCommandService.class);

    private final AircraftRepository repository;
    private final AircraftModelService models;
    private final PeerClient peerClient;
    private final PeerFanOut fanOut;
    private final Clock clock;
    private final String replicaId;
    private final TransactionTemplate transactions;

    public AircraftCommandService(AircraftRepository repository, AircraftModelService models, PeerClient peerClient,
                                  PeerFanOut fanOut, Clock clock, ReplicaProperties replica,
                                  PlatformTransactionManager transactionManager) {
        this.transactions = new TransactionTemplate(transactionManager);
        this.repository = repository;
        this.models = models;
        this.peerClient = peerClient;
        this.fanOut = fanOut;
        this.clock = clock;
        this.replicaId = replica.id();
    }

    public record RegisterAircraft(String registrationNumber, String modelName, LocalDate manufacturingDate,
                                   Integer seatingCapacity, String status) {}

    /**
     * US102 — regista uma aeronave no shard desta réplica. Sem transação à volta da verificação nos pares
     * (não se segura uma ligação à BD à espera da rede); duas criações simultâneas da mesma matrícula nesta
     * réplica são travadas pela chave primária (→ 409).
     */
    public Aggregated<AircraftView> register(RegisterAircraft cmd) {
        // 1. Validação local (400) antes de qualquer pedido na rede.
        RegistrationNumber reg = new RegistrationNumber(cmd.registrationNumber());
        ManufacturingDate date = new ManufacturingDate(cmd.manufacturingDate());
        SeatingCapacity seats = new SeatingCapacity(cmd.seatingCapacity());
        AircraftStatus status = cmd.status() == null || cmd.status().isBlank()
                ? AircraftStatus.AVAILABLE : AircraftStatus.parse(cmd.status());

        // 2. Unicidade: neste shard e nos dos pares.
        if (repository.existsById(reg)) {
            throw new AircraftAlreadyExistsException(reg.value(), "stored on replica " + replicaId);
        }
        AircraftModel model = models.requireModel(cmd.modelName());
        var remote = fanOut.askAll("aircraft uniqueness " + reg, p -> peerClient.findAircraft(p, reg.value()).orElse(null));
        if (!remote.responses().isEmpty()) {
            AircraftView existing = remote.responses().values().iterator().next();
            throw new AircraftAlreadyExistsException(reg.value(), "stored on replica " + existing.homeReplica());
        }
        if (!remote.unavailable().isEmpty()) {
            log.warn("Registering {} without confirming uniqueness on {} (unavailable) — AP trade-off",
                    reg, remote.unavailable());
        }

        // 3. Criação local.
        Aircraft aircraft = Aircraft.register(reg, model, date, seats, status, clock.instant(), replicaId);
        return new Aggregated<>(AircraftView.of(repository.save(aircraft)), remote.unavailable(), replicaId);
    }

    /** US105 — altera o estado; se a aeronave estiver noutro shard, reencaminha para a réplica dona. */
    public Aggregated<AircraftView> changeStatus(String registration, String newStatus, Long expectedVersion) {
        RegistrationNumber reg = new RegistrationNumber(registration);
        AircraftStatus status = AircraftStatus.parse(newStatus);
        if (expectedVersion == null) {
            throw new IllegalArgumentException("version is required (optimistic locking).");
        }
        Optional<AircraftView> local = transactions.execute(tx -> changeStatusLocally(reg, status, expectedVersion));
        if (local.isPresent()) {
            return Aggregated.local(local.get(), replicaId);
        }
        var remote = fanOut.askAllOnce("forward status change " + reg, p -> {
            try {
                return peerClient.changeStatus(p, reg.value(), status.name(), expectedVersion)
                        .<Object>map(v -> v).orElse(null);
            } catch (RemoteRejectionException rejected) {
                return rejected; // o par tem a aeronave mas recusou (ex.: versão desatualizada)
            }
        });
        for (Object outcome : remote.responses().values()) {
            if (outcome instanceof RemoteRejectionException rejected) throw rejected;
            AircraftView updated = (AircraftView) outcome;
            log.info("Status change of {} forwarded to owner replica {}", reg, updated.homeReplica());
            return new Aggregated<>(updated, remote.unavailable(), updated.homeReplica());
        }
        throw new AircraftNotFoundException(reg.value(), remote.unavailable());
    }

    /** Altera o estado só se a aeronave estiver neste shard (usado também pela API interna). */
    @Transactional
    public Optional<AircraftView> changeStatusLocally(RegistrationNumber reg, AircraftStatus status, Long expectedVersion) {
        return repository.findById(reg).map(aircraft -> {
            aircraft.changeStatus(status, expectedVersion, clock.instant());
            return AircraftView.of(repository.saveAndFlush(aircraft));
        });
    }
}
