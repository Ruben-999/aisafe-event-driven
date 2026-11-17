package pt.isep.sidis.aisafe.airports.application;

import org.springframework.stereotype.Service;
import pt.isep.sidis.aisafe.airports.domain.AirportSearchCriteria;
import pt.isep.sidis.aisafe.airports.infrastructure.remote.OtherComponentsClient;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Relatórios sobre os aeroportos de todos os shards:
 * <ul>
 *   <li>US210 — mais movimentados por número de rotas: no monólito era um JOIN com a tabela de rotas; agora o
 *       Airports pede ao Routes as contagens já agregadas e junta-as com os aeroportos (composição via API);</li>
 *   <li>US211 — agrupados por região ou país.</li>
 * </ul>
 */
@Service
public class AirportStatsService {

    private static final String UNSPECIFIED = "Unspecified";

    private final AirportQueryService airports;
    private final OtherComponentsClient others;

    public AirportStatsService(AirportQueryService airports, OtherComponentsClient others) {
        this.airports = airports;
        this.others = others;
    }

    public record BusyAirport(String iataCode, String name, long routeCount) {}

    public record AirportGroup(String groupKey, List<AirportView> airports) {}

    /** US210 — aeroportos ordenados por nº de rotas (origem + destino), com Top-N opcional. */
    public Aggregated<List<BusyAirport>> busiest(Integer limit) {
        if (limit != null && limit <= 0) {
            throw new IllegalArgumentException("limit must be a positive integer.");
        }
        Aggregated<List<AirportView>> all = airports.search(AirportSearchCriteria.all());
        Map<String, Long> counts = others.routeCountsByAirport().stream()
                .filter(c -> c.iataCode() != null)
                .collect(Collectors.toMap(c -> c.iataCode().toUpperCase(), RouteCount::routeCount, Long::sum));
        var ranked = all.value().stream()
                .map(a -> new BusyAirport(a.iataCode(), a.name(), counts.getOrDefault(a.iataCode(), 0L)))
                .sorted(Comparator.comparingLong(BusyAirport::routeCount).reversed().thenComparing(BusyAirport::iataCode));
        List<BusyAirport> result = (limit == null ? ranked : ranked.limit(limit)).toList();
        return new Aggregated<>(result, all.unavailableReplicas(), all.servedBy());
    }

    /** US211 — aeroportos agrupados por região ou país (grupos ordenados pela chave). */
    public Aggregated<List<AirportGroup>> grouped(String by) {
        Function<AirportView, String> key = keyFor(by);
        Aggregated<List<AirportView>> all = airports.search(AirportSearchCriteria.all());
        List<AirportGroup> groups = all.value().stream()
                .collect(Collectors.groupingBy(key, TreeMap::new, Collectors.toList()))
                .entrySet().stream()
                .map(e -> new AirportGroup(e.getKey(), e.getValue()))
                .toList();
        return new Aggregated<>(groups, all.unavailableReplicas(), all.servedBy());
    }

    private static Function<AirportView, String> keyFor(String by) {
        if (by == null) {
            throw new IllegalArgumentException("'by' is required. Allowed values: region, country.");
        }
        return switch (by.trim().toLowerCase()) {
            case "region" -> a -> blankToUnspecified(a.region());
            case "country" -> a -> blankToUnspecified(a.country());
            default -> throw new IllegalArgumentException("Invalid 'by' value '" + by + "'. Allowed values: region, country.");
        };
    }

    private static String blankToUnspecified(String value) {
        return value == null || value.isBlank() ? UNSPECIFIED : value;
    }
}
