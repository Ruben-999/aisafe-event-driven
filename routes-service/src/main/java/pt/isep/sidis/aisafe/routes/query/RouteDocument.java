package pt.isep.sidis.aisafe.routes.query;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import pt.isep.sidis.aisafe.routes.application.HistoryView;
import pt.isep.sidis.aisafe.routes.application.RouteEventPayload;
import pt.isep.sidis.aisafe.routes.application.RouteView;

import java.time.Instant;
import java.util.List;

/**
 * Modelo de leitura de uma rota (coleção {@code route_view}), com o histórico de alterações (US111) já embutido: a
 * consulta é a leitura de um documento, sem joins.
 *
 * @param version versão do agregado na dona; a projeção ignora eventos com versão ≤ a esta
 */
@Document("route_view")
public record RouteDocument(@Id String id, @Indexed String originIata, @Indexed String destinationIata, Double distanceKm,
                            Integer estimatedFlightTimeMinutes, Double minimumRangeKm, Integer minimumCapacity,
                            @Indexed String status, Long version, String ownerInstance, Instant createdAt,
                            List<HistoryView> history) {

    public static RouteDocument of(RouteEventPayload p) {
        return new RouteDocument(p.id(), p.originIata(), p.destinationIata(), p.distanceKm(),
                p.estimatedFlightTimeMinutes(), p.minimumRangeKm(), p.minimumCapacity(), p.status(), p.version(),
                p.homeReplica(), p.createdAt(), p.history() == null ? List.of() : p.history());
    }

    public RouteView toView() {
        return new RouteView(id, originIata, destinationIata, distanceKm, estimatedFlightTimeMinutes, minimumRangeKm,
                minimumCapacity, status, version, ownerInstance, createdAt);
    }
}
