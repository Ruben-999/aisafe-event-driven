package pt.isep.sidis.aisafe.routes.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import pt.isep.sidis.aisafe.routes.domain.*;
import pt.isep.sidis.aisafe.routes.infrastructure.peers.PeerClient;
import pt.isep.sidis.aisafe.routes.infrastructure.peers.PeerFanOut;
import pt.isep.sidis.aisafe.routes.infrastructure.peers.ReplicaProperties;
import pt.isep.sidis.aisafe.routes.infrastructure.remote.OtherComponentsClient;

import java.time.Clock;
import java.util.Optional;

/**
 * Escritas de rotas num sistema particionado:
 * <ul>
 *   <li><b>Criação (US110)</b> — valida os dois aeroportos no componente Airports (existem e estão operacionais),
 *       calcula a distância com as coordenadas recebidas, verifica nos pares que o par origem-destino não existe
 *       noutro shard e grava na réplica que recebeu o pedido.</li>
 *   <li><b>Alterações (US112)</b> — executadas na réplica dona; se o pedido chegar a outra réplica, é reencaminhado.</li>
 * </ul>
 */
@Service
public class RouteCommandService {

    private static final Logger log = LoggerFactory.getLogger(RouteCommandService.class);

    private final FlightRouteRepository repository;
    private final PeerClient peerClient;
    private final PeerFanOut fanOut;
    private final OtherComponentsClient others;
    private final Clock clock;
    private final String replicaId;
    private final TransactionTemplate transactions;

    public RouteCommandService(FlightRouteRepository repository, PeerClient peerClient, PeerFanOut fanOut,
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

    public record CreateRoute(String originIata, String destinationIata, Integer estimatedFlightTimeMinutes,
                              Double minimumRangeKm, Integer minimumCapacity) {}

    /** US110 — cria uma rota no shard desta réplica. */
    public Aggregated<RouteView> create(CreateRoute cmd) {
        // 1. Validação local (400) antes de qualquer pedido na rede.
        IataCode origin = new IataCode(cmd.originIata());
        IataCode destination = new IataCode(cmd.destinationIata());
        if (origin.equals(destination)) {
            throw new IllegalArgumentException("Origin and destination must be different airports.");
        }
        RouteRequirements requirements = new RouteRequirements(cmd.minimumRangeKm(), cmd.minimumCapacity());
        if (cmd.estimatedFlightTimeMinutes() == null || cmd.estimatedFlightTimeMinutes() <= 0) {
            throw new IllegalArgumentException("Estimated flight time must be a positive number of minutes.");
        }

        // 2. Unicidade do par origem-destino: neste shard e nos dos pares.
        repository.findByOriginIataAndDestinationIata(origin.value(), destination.value()).ifPresent(r -> {
            throw new RouteAlreadyExistsException(origin.value(), destination.value(), "stored on replica " + replicaId);
        });
        RouteSearchCriteria pair = RouteSearchCriteria.between(origin.value(), destination.value());
        var remote = fanOut.askAll("route uniqueness " + origin + "-" + destination, p -> {
            var found = peerClient.search(p, pair);
            return found.isEmpty() ? null : found.get(0);
        });
        if (!remote.responses().isEmpty()) {
            RouteView existing = remote.responses().values().iterator().next();
            throw new RouteAlreadyExistsException(origin.value(), destination.value(), "stored on replica " + existing.homeReplica());
        }
        if (!remote.unavailable().isEmpty()) {
            log.warn("Creating route {}-{} without confirming uniqueness on {} (unavailable) — AP trade-off",
                    origin, destination, remote.unavailable());
        }

        // 3. Aeroportos no componente Airports (todo em baixo → 503: sem coordenadas não há distância).
        AirportInfo from = operationalAirport(origin);
        AirportInfo to = operationalAirport(destination);
        double distance = GreatCircleDistance.km(from.latitude(), from.longitude(), to.latitude(), to.longitude());

        // 4. Criação local.
        FlightRoute route = FlightRoute.create(RouteId.generate(), origin, destination, distance, requirements,
                cmd.estimatedFlightTimeMinutes(), clock.instant(), replicaId);
        return new Aggregated<>(RouteView.of(repository.save(route)), remote.unavailable(), replicaId);
    }

    /** US112 — atualiza e/ou ativa/desativa a rota na réplica dona (aqui, ou reencaminhado para um par). */
    public Aggregated<RouteView> update(String id, RouteUpdate update) {
        RouteId routeId = new RouteId(id);
        validate(update);
        Optional<RouteView> local = transactions.execute(tx -> updateLocally(routeId, update));
        if (local.isPresent()) {
            return Aggregated.local(local.get(), replicaId);
        }
        var remote = fanOut.askAllOnce("forward update " + routeId, p -> {
            try {
                return peerClient.update(p, routeId.value(), update).<Object>map(v -> v).orElse(null);
            } catch (RemoteRejectionException rejected) {
                return rejected; // o par é o dono mas recusou (ex.: estado já é o pedido, valores inválidos)
            }
        });
        for (Object outcome : remote.responses().values()) {
            if (outcome instanceof RemoteRejectionException rejected) throw rejected;
            RouteView updated = (RouteView) outcome;
            log.info("Update of route {} forwarded to owner replica {}", routeId, updated.homeReplica());
            return new Aggregated<>(updated, remote.unavailable(), updated.homeReplica());
        }
        throw new RouteNotFoundException(routeId.value(), remote.unavailable());
    }

    /** Aplica a alteração só se a rota estiver neste shard (usado também pela API interna). */
    @Transactional
    public Optional<RouteView> updateLocally(RouteId id, RouteUpdate update) {
        validate(update);
        return repository.findById(id.value()).map(route -> {
            var now = clock.instant();
            route.updateDetails(update.minimumRangeKm(), update.minimumCapacity(), update.estimatedFlightTimeMinutes(), now);
            if (update.status() != null) {
                route.changeStatus(RouteStatus.parse(update.status()), now);
            }
            return RouteView.of(repository.saveAndFlush(route));
        });
    }

    private static void validate(RouteUpdate update) {
        if (update == null || update.isEmpty()) {
            throw new IllegalArgumentException(
                    "Nothing to update: send minimumRangeKm, minimumCapacity, estimatedFlightTimeMinutes and/or status.");
        }
        if (update.status() != null) RouteStatus.parse(update.status());
    }

    private AirportInfo operationalAirport(IataCode code) {
        AirportInfo airport = others.findAirport(code.value())
                .orElseThrow(() -> new IllegalStateException("Airport " + code + " does not exist in the Airports component."));
        if (!airport.operational()) {
            throw new IllegalStateException("Airport " + code + " is not operational (status: " + airport.status() + ").");
        }
        if (airport.latitude() == null || airport.longitude() == null) {
            throw new IllegalStateException("Airport " + code + " has no coordinates.");
        }
        return airport;
    }
}
