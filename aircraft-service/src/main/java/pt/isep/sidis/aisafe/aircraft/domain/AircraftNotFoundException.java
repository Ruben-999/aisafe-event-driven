package pt.isep.sidis.aisafe.aircraft.domain;

import java.util.List;

public class AircraftNotFoundException extends RuntimeException {

    private final List<String> unavailableReplicas;

    public AircraftNotFoundException(String registrationNumber) {
        this(registrationNumber, List.of());
    }

    /**
     * Não encontrada em nenhuma réplica que respondeu. Se alguma réplica não respondeu, a aeronave pode
     * existir no shard dela: a mensagem di-lo (resposta parcial).
     */
    public AircraftNotFoundException(String registrationNumber, List<String> unavailableReplicas) {
        super("Aircraft with registration number '" + registrationNumber + "' not found"
                + (unavailableReplicas.isEmpty() ? "." : " on the reachable replicas (unavailable: "
                + String.join(", ", unavailableReplicas) + " — it may be stored there)."));
        this.unavailableReplicas = List.copyOf(unavailableReplicas);
    }

    public List<String> unavailableReplicas() {
        return unavailableReplicas;
    }
}
