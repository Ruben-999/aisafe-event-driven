package pt.isep.sidis.aisafe.flightops.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import pt.isep.sidis.aisafe.flightops.domain.ScheduledFlightRepository;
import pt.isep.sidis.aisafe.flightops.infrastructure.peers.PeerFanOut;
import pt.isep.sidis.aisafe.flightops.infrastructure.peers.ReplicaProperties;

import java.util.Map;

/** Estado desta réplica (para a demonstração): voos no shard local e circuit breakers dos pares. */
@Tag(name = "Replica")
@RestController
public class ReplicaInfoController {

    private final ReplicaProperties replica;
    private final PeerFanOut fanOut;
    private final ScheduledFlightRepository flights;

    public ReplicaInfoController(ReplicaProperties replica, PeerFanOut fanOut, ScheduledFlightRepository flights) {
        this.replica = replica;
        this.fanOut = fanOut;
        this.flights = flights;
    }

    @Operation(summary = "Replica id, local shard size and circuit breaker state of each peer")
    @GetMapping("/api/replica")
    public Map<String, Object> info() {
        return Map.of("replicaId", replica.id(), "localFlights", flights.count(), "peers", fanOut.circuitStates());
    }
}
