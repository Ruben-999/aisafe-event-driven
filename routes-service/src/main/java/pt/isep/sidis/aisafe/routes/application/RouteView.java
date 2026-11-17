package pt.isep.sidis.aisafe.routes.application;

import pt.isep.sidis.aisafe.routes.domain.FlightRoute;

import java.time.Instant;

/**
 * Representação de uma rota trocada entre réplicas (API interna) e com outros componentes. Os nomes dos campos são
 * os do contrato em docs/Contratos-API.md (o Aircraft lê-os como {@code RouteSummary}); {@code homeReplica} mostra
 * em que shard a rota está guardada.
 */
public record RouteView(String id, String originIata, String destinationIata, Double distanceKm,
                        Integer estimatedFlightTimeMinutes, Double minimumRangeKm, Integer minimumCapacity,
                        String status, Long version, String homeReplica, Instant createdAt) {

    public static RouteView of(FlightRoute r) {
        return new RouteView(r.getId().value(), r.getOrigin().value(), r.getDestination().value(), r.getDistanceKm(),
                r.getEstimatedFlightTimeMinutes(), r.getRequirements().minRangeKm(), r.getRequirements().minCapacity(),
                r.getStatus().name(), r.getVersion(), r.getHomeReplica(), r.getCreatedAt());
    }

    public boolean active() {
        return "ACTIVE".equals(status);
    }

    /** Par origem-destino duplicado em dois shards: ganha a rota mais antiga (regra igual em todas as réplicas). */
    public boolean createdBefore(RouteView other) {
        int cmp = createdAt.compareTo(other.createdAt);
        return cmp < 0 || (cmp == 0 && homeReplica.compareTo(other.homeReplica) < 0);
    }

    public String pairKey() {
        return originIata + "-" + destinationIata;
    }
}
