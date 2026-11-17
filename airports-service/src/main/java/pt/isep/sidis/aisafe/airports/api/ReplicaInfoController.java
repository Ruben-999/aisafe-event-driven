package pt.isep.sidis.aisafe.airports.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import pt.isep.sidis.aisafe.airports.domain.AirportRepository;
import pt.isep.sidis.aisafe.airports.infrastructure.peers.PeerFanOut;
import pt.isep.sidis.aisafe.airports.infrastructure.peers.ReplicaProperties;

import java.util.Map;

/** Estado desta réplica (para a demonstração): tamanho do shard local e circuit breaker de cada par. */
@Tag(name = "Replica")
@RestController
public class ReplicaInfoController {

    private final ReplicaProperties replica;
    private final PeerFanOut fanOut;
    private final AirportRepository airports;

    public ReplicaInfoController(ReplicaProperties replica, PeerFanOut fanOut, AirportRepository airports) {
        this.replica = replica;
        this.fanOut = fanOut;
        this.airports = airports;
    }

    @Operation(summary = "Replica id, local shard size and circuit breaker state of each peer")
    @GetMapping("/api/replica")
    public Map<String, Object> info() {
        return Map.of("replicaId", replica.id(), "localAirports", airports.count(), "peers", fanOut.circuitStates());
    }
}
