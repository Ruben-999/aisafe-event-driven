package pt.isep.sidis.aisafe.flightops.domain;

import java.util.List;

/** Voo inexistente; se um par não respondeu, o voo pode estar no shard dele — 404. */
public class NotFoundException extends RuntimeException {

    private final List<String> unavailableReplicas;

    public NotFoundException(String what, List<String> unavailableReplicas) {
        super(what + " not found" + (unavailableReplicas.isEmpty() ? "."
                : " on the reachable replicas (unavailable: " + String.join(", ", unavailableReplicas)
                + " — it may be stored there)."));
        this.unavailableReplicas = List.copyOf(unavailableReplicas);
    }

    public List<String> unavailableReplicas() {
        return unavailableReplicas;
    }
}
