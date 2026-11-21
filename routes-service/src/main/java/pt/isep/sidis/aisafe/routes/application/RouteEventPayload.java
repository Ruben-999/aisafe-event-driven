package pt.isep.sidis.aisafe.routes.application;

import java.time.Instant;
import java.util.List;

/**
 * Payload dos eventos {@code routes.route.*} (event-carried state transfer, {@code docs/Eventos.md}): o estado
 * completo da rota depois da alteração. Os campos do contrato (id, origem, destino, distância, duração, requisitos,
 * estado) são os que o Flight Ops, o Aircraft e o Airports leem; {@code history} (US111) só interessa ao lado de
 * leitura do próprio Routes e os outros ignoram-no (<i>tolerant reader</i>).
 */
public record RouteEventPayload(String id, String originIata, String destinationIata, Double distanceKm,
                                Integer estimatedFlightTimeMinutes, Double minimumRangeKm, Integer minimumCapacity,
                                String status, Long version, String homeReplica, Instant createdAt,
                                List<HistoryView> history) {

    public static RouteEventPayload of(RouteView v, List<HistoryView> history) {
        return new RouteEventPayload(v.id(), v.originIata(), v.destinationIata(), v.distanceKm(),
                v.estimatedFlightTimeMinutes(), v.minimumRangeKm(), v.minimumCapacity(), v.status(), v.version(),
                v.homeReplica(), v.createdAt(), history);
    }

    public RouteView toView() {
        return new RouteView(id, originIata, destinationIata, distanceKm, estimatedFlightTimeMinutes, minimumRangeKm,
                minimumCapacity, status, version, homeReplica, createdAt);
    }
}
