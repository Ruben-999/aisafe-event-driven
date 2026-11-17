package pt.isep.sidis.aisafe.routes.domain;

import java.util.UUID;

/**
 * Value Object — identidade de uma rota (UUID). Gerado na réplica que cria a rota: ao contrário de um IDENTITY da
 * BD, nunca colide entre réplicas. É também a chave de partição (sharding).
 */
public record RouteId(String value) {

    public RouteId {
        try {
            value = UUID.fromString(value == null ? "" : value.trim()).toString();
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid route id (expected a UUID): " + value);
        }
    }

    public static RouteId generate() {
        return new RouteId(UUID.randomUUID().toString());
    }

    @Override
    public String toString() {
        return value;
    }
}
