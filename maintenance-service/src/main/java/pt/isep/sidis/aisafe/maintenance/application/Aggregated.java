package pt.isep.sidis.aisafe.maintenance.application;

import java.util.List;

/**
 * Resultado de uma operação que pode ter envolvido réplicas pares.
 *
 * @param value                o resultado (juntando o local com o dos pares que responderam)
 * @param unavailableReplicas  pares que não responderam (em baixo, timeout ou circuito aberto) — se não estiver
 *                             vazia, o resultado pode estar incompleto (resposta parcial, AP)
 * @param servedBy             réplica que tinha o dado (num GET reencaminhado), para se ver o P2P a funcionar
 */
public record Aggregated<T>(T value, List<String> unavailableReplicas, String servedBy) {

    public Aggregated {
        unavailableReplicas = unavailableReplicas == null ? List.of() : List.copyOf(unavailableReplicas);
    }

    public static <T> Aggregated<T> local(T value, String replicaId) {
        return new Aggregated<>(value, List.of(), replicaId);
    }

    public boolean partial() {
        return !unavailableReplicas.isEmpty();
    }
}
