package pt.isep.sidis.aisafe.airports.domain;

import java.util.List;

public class AirportNotFoundException extends RuntimeException {

    private final List<String> unavailableReplicas;

    public AirportNotFoundException(String iataCode) {
        this(iataCode, List.of());
    }

    /** Não encontrado nas réplicas que responderam; se alguma não respondeu, pode estar no shard dela. */
    public AirportNotFoundException(String iataCode, List<String> unavailableReplicas) {
        super("Airport '" + iataCode + "' not found" + (unavailableReplicas.isEmpty() ? "."
                : " on the reachable replicas (unavailable: " + String.join(", ", unavailableReplicas)
                + " — it may be stored there)."));
        this.unavailableReplicas = List.copyOf(unavailableReplicas);
    }

    public List<String> unavailableReplicas() {
        return unavailableReplicas;
    }
}
