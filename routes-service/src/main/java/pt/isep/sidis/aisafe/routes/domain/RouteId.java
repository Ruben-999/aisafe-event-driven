package pt.isep.sidis.aisafe.routes.domain;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Value Object — identidade de uma rota (UUID). É também a chave de partição: a instância dona de uma rota é
 * {@code hash(id) mod 2} (Desenho §5.3).
 *
 * <p>No A2 o id é <b>determinístico do par</b> origem-destino ({@link #forPair}): o par é único, por isso todos os
 * pedidos sobre a mesma rota vão para a mesma dona, e duas criações do mesmo par em instâncias diferentes geram o
 * mesmo id → a dona recusa a segunda (409). A unicidade do par passa a ser uma verificação local.</p>
 */
public record RouteId(String value) {

    public RouteId {
        try {
            value = UUID.fromString(value == null ? "" : value.trim()).toString();
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid route id (expected a UUID): " + value);
        }
    }

    /** Id aleatório (só nos testes do domínio: no sistema o id é sempre o do par). */
    public static RouteId generate() {
        return new RouteId(UUID.randomUUID().toString());
    }

    /** Id determinístico do par: {@code UUID.nameUUIDFromBytes("route:LIS-OPO")} ({@code docs/Eventos.md}). */
    public static RouteId forPair(IataCode origin, IataCode destination) {
        return new RouteId(UUID.nameUUIDFromBytes(("route:" + origin.value() + "-" + destination.value())
                .getBytes(StandardCharsets.UTF_8)).toString());
    }

    @Override
    public String toString() {
        return value;
    }
}
