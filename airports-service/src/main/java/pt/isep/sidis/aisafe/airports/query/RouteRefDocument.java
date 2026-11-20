package pt.isep.sidis.aisafe.airports.query;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * O que o Airports sabe de cada rota (coleção {@code route_ref}), a partir de {@code routes.route.*}: só a origem, o
 * destino e o estado. Serve a estatística US210 (aeroportos mais movimentados), que no A1 era um GET ao endpoint
 * {@code stats/by-airport} do Routes.
 */
@Document("route_ref")
public record RouteRefDocument(@Id String id, String originIata, String destinationIata, String status, long version) {
}
