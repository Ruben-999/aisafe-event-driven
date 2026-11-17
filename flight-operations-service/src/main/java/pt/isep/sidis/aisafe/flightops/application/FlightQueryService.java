package pt.isep.sidis.aisafe.flightops.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.flightops.domain.NotFoundException;
import pt.isep.sidis.aisafe.flightops.domain.ScheduledFlightRepository;
import pt.isep.sidis.aisafe.flightops.infrastructure.peers.PeerClient;
import pt.isep.sidis.aisafe.flightops.infrastructure.peers.PeerFanOut;
import pt.isep.sidis.aisafe.flightops.infrastructure.peers.ReplicaProperties;

import java.util.*;

/**
 * Consultas de voos com <b>reencaminhamento peer-to-peer</b>: voo por id no shard local e, se não estiver, em todos os
 * pares em paralelo; voos de uma aeronave (US213) juntam todos os shards. Se algum par não responder, a resposta é
 * dada na mesma e marcada como parcial (AP) — ao contrário da criação, que precisa de todos (ver FlightCommandService).
 */
@Service
public class FlightQueryService {

    private static final Logger log = LoggerFactory.getLogger(FlightQueryService.class);

    private final ScheduledFlightRepository repository;
    private final PeerClient peerClient;
    private final PeerFanOut fanOut;
    private final String replicaId;

    public FlightQueryService(ScheduledFlightRepository repository, PeerClient peerClient, PeerFanOut fanOut,
                              ReplicaProperties replica) {
        this.repository = repository;
        this.peerClient = peerClient;
        this.fanOut = fanOut;
        this.replicaId = replica.id();
    }

    public Aggregated<FlightView> find(String id) {
        String key = validId(id);
        Optional<FlightView> local = findLocal(key);
        if (local.isPresent()) {
            return Aggregated.local(local.get(), replicaId);
        }
        var remote = fanOut.askAll("find scheduled flight " + key, p -> peerClient.findFlight(p, key).orElse(null));
        FlightView found = remote.responses().values().stream().findFirst()
                .orElseThrow(() -> new NotFoundException("Scheduled flight '" + key + "'", remote.unavailable()));
        log.info("Scheduled flight {} not stored here; served by peer replica {}", key, found.homeReplica());
        return new Aggregated<>(found, remote.unavailable(), found.homeReplica());
    }

    /** Voos de uma aeronave em todos os shards (local ∪ pares), por ordem de partida. */
    public Aggregated<List<FlightView>> byAircraft(String registration) {
        String reg = normalize(registration);
        Map<String, FlightView> merged = new LinkedHashMap<>();
        localByAircraft(reg).forEach(v -> merged.put(v.id(), v));
        var remote = fanOut.askAll("flights of aircraft " + reg, p -> peerClient.flightsOfAircraft(p, reg));
        remote.responses().values().forEach(list -> list.forEach(v -> merged.putIfAbsent(v.id(), v)));
        List<FlightView> result = new ArrayList<>(merged.values());
        result.sort(Comparator.comparing(FlightView::departure).thenComparing(FlightView::id));
        return new Aggregated<>(result, remote.unavailable(), replicaId);
    }

    @Transactional(readOnly = true)
    public Optional<FlightView> findLocal(String id) {
        return repository.findById(id).map(FlightView::of);
    }

    @Transactional(readOnly = true)
    public List<FlightView> localByAircraft(String registration) {
        return repository.findByAircraftRegistrationOrderByScheduleDateAscScheduleTimeAsc(normalize(registration))
                .stream().map(FlightView::of).toList();
    }

    static String normalize(String registration) {
        if (registration == null || registration.isBlank()) {
            throw new IllegalArgumentException("Aircraft registration is required.");
        }
        return registration.trim().toUpperCase();
    }

    static String validId(String id) {
        try {
            return UUID.fromString(id == null ? "" : id.trim()).toString();
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid scheduled flight id (expected a UUID): " + id);
        }
    }
}
