package pt.isep.sidis.aisafe.aircraft.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftModelRepository;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftRepository;
import pt.isep.sidis.aisafe.aircraft.infrastructure.peers.PeerFanOut;
import pt.isep.sidis.aisafe.aircraft.infrastructure.peers.ReplicaProperties;

import java.util.Map;

/**
 * Estado desta réplica, para a demonstração e para diagnóstico: que dados guarda localmente (o shard) e
 * em que estado está o circuit breaker de cada par.
 */
@Tag(name = "Replica")
@RestController
public class ReplicaInfoController {

    private final ReplicaProperties replica;
    private final PeerFanOut fanOut;
    private final AircraftRepository aircraft;
    private final AircraftModelRepository models;

    public ReplicaInfoController(ReplicaProperties replica, PeerFanOut fanOut, AircraftRepository aircraft,
                                 AircraftModelRepository models) {
        this.replica = replica;
        this.fanOut = fanOut;
        this.aircraft = aircraft;
        this.models = models;
    }

    @Operation(summary = "Replica id, local shard size and circuit breaker state of each peer")
    @GetMapping("/api/replica")
    public Map<String, Object> info() {
        return Map.of(
                "replicaId", replica.id(),
                "localAircraft", aircraft.count(),
                "localAircraftModels", models.count(),
                "peers", fanOut.circuitStates());
    }
}
