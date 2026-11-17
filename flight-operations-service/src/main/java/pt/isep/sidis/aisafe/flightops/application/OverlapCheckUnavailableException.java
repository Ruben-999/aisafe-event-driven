package pt.isep.sidis.aisafe.flightops.application;

import java.util.List;

/**
 * Não foi possível confirmar em todos os shards que a aeronave está livre (um par não respondeu). O voo não é criado
 * (503): um duplo agendamento seria pior do que pedir ao ATCC que tente outra vez (ver docs/Decisoes.md D4).
 */
public class OverlapCheckUnavailableException extends RuntimeException {

    private final List<String> unavailableReplicas;

    public OverlapCheckUnavailableException(String registration, List<String> unavailableReplicas) {
        super("Cannot confirm that aircraft " + registration + " is free: replica(s) " + String.join(", ", unavailableReplicas)
                + " did not answer and may hold overlapping flights. The flight was not created; please retry later.");
        this.unavailableReplicas = List.copyOf(unavailableReplicas);
    }

    public List<String> unavailableReplicas() {
        return unavailableReplicas;
    }
}
