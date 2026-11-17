package pt.isep.sidis.aisafe.routes.domain;

import java.util.List;

/** Rota inexistente nas réplicas que responderam; se alguma não respondeu, pode estar no shard dela — 404. */
public class RouteNotFoundException extends RuntimeException {

    private final List<String> unavailableReplicas;

    public RouteNotFoundException(String id, List<String> unavailableReplicas) {
        super("Flight route '" + id + "' not found" + (unavailableReplicas.isEmpty() ? "."
                : " on the reachable replicas (unavailable: " + String.join(", ", unavailableReplicas)
                + " — it may be stored there)."));
        this.unavailableReplicas = List.copyOf(unavailableReplicas);
    }

    public List<String> unavailableReplicas() {
        return unavailableReplicas;
    }
}
