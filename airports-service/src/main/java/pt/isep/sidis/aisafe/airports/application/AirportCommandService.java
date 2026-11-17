package pt.isep.sidis.aisafe.airports.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import pt.isep.sidis.aisafe.airports.domain.Airport;
import pt.isep.sidis.aisafe.airports.domain.AirportAlreadyExistsException;
import pt.isep.sidis.aisafe.airports.domain.AirportDetails;
import pt.isep.sidis.aisafe.airports.domain.AirportNotFoundException;
import pt.isep.sidis.aisafe.airports.domain.AirportRepository;
import pt.isep.sidis.aisafe.airports.domain.Facility;
import pt.isep.sidis.aisafe.airports.domain.IataCode;
import pt.isep.sidis.aisafe.airports.domain.Photo;
import pt.isep.sidis.aisafe.airports.domain.Runway;
import pt.isep.sidis.aisafe.airports.infrastructure.peers.PeerClient;
import pt.isep.sidis.aisafe.airports.infrastructure.peers.PeerFanOut;
import pt.isep.sidis.aisafe.airports.infrastructure.peers.ReplicaProperties;
import pt.isep.sidis.aisafe.airports.infrastructure.remote.OtherComponentsClient;

import java.time.Clock;
import java.util.List;
import java.util.Optional;

/**
 * Escritas de aeroportos num sistema particionado:
 * <ul>
 *   <li><b>Registo (US106)</b> — fica na réplica que recebe o pedido, depois de confirmar nos pares que o código
 *       IATA não existe noutro shard (se um par não responder, cria na mesma e assinala-o: AP).</li>
 *   <li><b>Alterações (US106a, US109, US207, US208)</b> — executadas na réplica dona; se o pedido chegar a outra
 *       réplica, o comando é reencaminhado para a dona.</li>
 *   <li><b>Certificação (US106a)</b> — antes de certificar, confirma no componente Aircraft que o modelo existe e
 *       é desse fabricante (o monólito não validava).</li>
 * </ul>
 */
@Service
public class AirportCommandService {

    private static final Logger log = LoggerFactory.getLogger(AirportCommandService.class);

    private final AirportRepository repository;
    private final PeerClient peerClient;
    private final PeerFanOut fanOut;
    private final OtherComponentsClient others;
    private final Clock clock;
    private final String replicaId;
    private final TransactionTemplate transactions;

    public AirportCommandService(AirportRepository repository, PeerClient peerClient, PeerFanOut fanOut,
                                 OtherComponentsClient others, Clock clock, ReplicaProperties replica,
                                 PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.peerClient = peerClient;
        this.fanOut = fanOut;
        this.others = others;
        this.clock = clock;
        this.replicaId = replica.id();
        this.transactions = new TransactionTemplate(transactionManager);
    }

    public record RegisterAirport(String iataCode, String name, String city, String country, String region,
                                  String timezone, Double latitude, Double longitude, List<Runway> runways,
                                  List<Facility> facilities, List<Photo> photos) {}

    /** US106 — regista um aeroporto no shard desta réplica. */
    public Aggregated<AirportView> register(RegisterAirport cmd) {
        IataCode code = new IataCode(cmd.iataCode());
        AirportDetails details = new AirportDetails(cmd.name(), cmd.city(), cmd.country(), cmd.region(),
                cmd.timezone(), cmd.latitude(), cmd.longitude());
        Airport airport = Airport.register(code, details, cmd.runways(), cmd.facilities(), cmd.photos(),
                clock.instant(), replicaId); // valida tudo antes de ir à rede

        if (repository.existsById(code)) {
            throw new AirportAlreadyExistsException(code.value(), "stored on replica " + replicaId);
        }
        var remote = fanOut.askAll("airport uniqueness " + code, p -> peerClient.findAirport(p, code.value()).orElse(null));
        if (!remote.responses().isEmpty()) {
            AirportView existing = remote.responses().values().iterator().next();
            throw new AirportAlreadyExistsException(code.value(), "stored on replica " + existing.homeReplica());
        }
        if (!remote.unavailable().isEmpty()) {
            log.warn("Registering {} without confirming uniqueness on {} (unavailable) — AP trade-off", code, remote.unavailable());
        }
        return new Aggregated<>(AirportView.of(repository.save(airport)), remote.unavailable(), replicaId);
    }

    /** Executa uma alteração na réplica dona do aeroporto (aqui, ou reencaminhada para um par). */
    public Aggregated<AirportView> execute(String iata, AirportCommand command) {
        IataCode code = new IataCode(iata);
        command.validate();
        if (command.type() == AirportCommand.Type.CERTIFY_MODEL) {
            verifyModelWithAircraft(command);
        }
        Optional<AirportView> local = transactions.execute(tx -> executeLocally(code, command));
        if (local.isPresent()) {
            return Aggregated.local(local.get(), replicaId);
        }
        var remote = fanOut.askAllOnce("forward " + command.type() + " " + code, p -> {
            try {
                return peerClient.execute(p, code.value(), command).<Object>map(v -> v).orElse(null);
            } catch (RemoteRejectionException rejected) {
                return rejected; // o par é o dono mas recusou (ex.: transição inválida, duplicado)
            }
        });
        for (Object outcome : remote.responses().values()) {
            if (outcome instanceof RemoteRejectionException rejected) throw rejected;
            AirportView updated = (AirportView) outcome;
            log.info("{} on {} forwarded to owner replica {}", command.type(), code, updated.homeReplica());
            return new Aggregated<>(updated, remote.unavailable(), updated.homeReplica());
        }
        throw new AirportNotFoundException(code.value(), remote.unavailable());
    }

    /** Aplica o comando só se o aeroporto estiver neste shard (usado também pela API interna). */
    @Transactional
    public Optional<AirportView> executeLocally(IataCode code, AirportCommand command) {
        return repository.findById(code).map(airport -> {
            command.applyTo(airport, clock.instant());
            return AirportView.of(repository.saveAndFlush(airport));
        });
    }

    private void verifyModelWithAircraft(AirportCommand command) {
        var model = others.findAircraftModel(command.modelName())
                .orElseThrow(() -> new IllegalStateException("Aircraft model '" + command.modelName()
                        + "' does not exist in the Aircraft component."));
        if (!model.manufacturer().equalsIgnoreCase(command.manufacturer())) {
            throw new IllegalStateException("Aircraft model '" + command.modelName() + "' is made by "
                    + model.manufacturer() + ", not " + command.manufacturer() + ".");
        }
    }
}
