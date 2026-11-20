package pt.isep.sidis.aisafe.routes.application.network;

import org.springframework.stereotype.Service;
import pt.isep.sidis.aisafe.routes.application.Aggregated;
import pt.isep.sidis.aisafe.messaging.ConditionalOnQuerySide;
import pt.isep.sidis.aisafe.routes.application.AirportCatalog;
import pt.isep.sidis.aisafe.routes.application.FlightUsageDirectory;
import pt.isep.sidis.aisafe.routes.application.RouteFlightCount;
import pt.isep.sidis.aisafe.routes.application.RouteQueryService;
import pt.isep.sidis.aisafe.routes.application.RouteView;
import pt.isep.sidis.aisafe.routes.application.UnknownAirportException;
import pt.isep.sidis.aisafe.routes.domain.IataCode;
import pt.isep.sidis.aisafe.routes.domain.RouteSearchCriteria;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Operações sobre a rede de rotas (todas as réplicas), usadas pelos utilizadores e por outros componentes:
 * <ul>
 *   <li>US209 rotas de/para um aeroporto · US214 rotas ativas ordenadas · US215 distância total · US216 alternativas</li>
 *   <li>Contratos: US203 rotas compatíveis (Aircraft) · US210 nº de rotas por aeroporto (Airports)</li>
 * </ul>
 * No monólito eram queries/JOINs numa só BD; no A1 a rede era a junção dos shards das réplicas e o que pertencia a
 * outros componentes era pedido pela API deles. No A2 tudo vem das projeções locais (MongoDB) desta instância: as
 * rotas ({@code routes.route.*}), o catálogo de aeroportos ({@code airports.airport.*}) e os voos
 * ({@code flightops.flight.*}).
 */
@Service
@ConditionalOnQuerySide
public class RouteNetworkService {

    private final RouteQueryService queries;
    private final AirportCatalog airports;
    private final FlightUsageDirectory usage;
    private final Map<String, RouteSortStrategy> sortStrategies;
    private final RouteSearchStrategy searchStrategy;

    public RouteNetworkService(RouteQueryService queries, AirportCatalog airports, FlightUsageDirectory usage,
                               List<RouteSortStrategy> sortStrategies, RouteSearchStrategy searchStrategy) {
        this.queries = queries;
        this.airports = airports;
        this.usage = usage;
        this.sortStrategies = sortStrategies.stream().collect(Collectors.toMap(RouteSortStrategy::key, Function.identity()));
        this.searchStrategy = searchStrategy;
    }

    public record NetworkDistance(double totalDistanceKm, int activeRoutes) {}

    public record AirportRouteCount(String iataCode, long routeCount) {}

    /**
     * US209 — rotas que partem de ou chegam a um aeroporto. Confirma no catálogo local dos aeroportos (alimentado por
     * {@code airports.airport.*}) que o aeroporto existe (404); não depende de o Airports estar no ar.
     */
    public Aggregated<List<RouteView>> byAirport(String iata) {
        IataCode code = new IataCode(iata);
        if (!airports.exists(code.value())) {
            throw new UnknownAirportException(code.value());
        }
        return queries.search(RouteSearchCriteria.touching(code.value()));
    }

    /** US214 — rotas ativas ordenadas por popularidade (projeção local de {@code flightops.flight.*}) ou por distância. */
    public Aggregated<List<RouteUsage>> activeRoutes(String sortBy) {
        String key = sortBy == null || sortBy.isBlank() ? "popularity" : sortBy.trim().toLowerCase();
        RouteSortStrategy strategy = sortStrategies.get(key);
        if (strategy == null) {
            throw new IllegalArgumentException("Invalid sortBy '" + sortBy + "'. Allowed values: " + new TreeSet<>(sortStrategies.keySet()));
        }
        Aggregated<List<RouteView>> network = queries.search(RouteSearchCriteria.activeNetwork());
        Map<String, Long> flights = strategy.needsUsage()
                ? usage.flightsByRoute().stream().collect(Collectors.toMap(RouteFlightCount::routeId, RouteFlightCount::flights, Long::sum))
                : null;
        List<RouteUsage> usages = network.value().stream()
                .map(r -> new RouteUsage(r, flights == null ? null : flights.getOrDefault(r.id(), 0L)))
                .toList();
        return new Aggregated<>(strategy.sort(usages), network.unavailableReplicas(), network.servedBy());
    }

    /** US215 — soma das distâncias das rotas ativas de todos os shards. */
    public Aggregated<NetworkDistance> totalDistance() {
        Aggregated<List<RouteView>> network = queries.search(RouteSearchCriteria.activeNetwork());
        double total = network.value().stream().mapToDouble(RouteView::distanceKm).sum();
        return new Aggregated<>(new NetworkDistance(Math.round(total * 10.0) / 10.0, network.value().size()),
                network.unavailableReplicas(), network.servedBy());
    }

    /** US216 — itinerários com menos escalas entre dois aeroportos, sobre a rede ativa de todos os shards. */
    public Aggregated<List<Itinerary>> alternatives(String origin, String destination) {
        IataCode from = new IataCode(origin);
        IataCode to = new IataCode(destination);
        if (from.equals(to)) {
            throw new IllegalArgumentException("Origin and destination must be different airports.");
        }
        for (IataCode code : List.of(from, to)) {
            if (!airports.exists(code.value())) {
                throw new UnknownAirportException(code.value());
            }
        }
        Aggregated<List<RouteView>> network = queries.search(RouteSearchCriteria.activeNetwork());
        return new Aggregated<>(searchStrategy.search(network.value(), from.value(), to.value()),
                network.unavailableReplicas(), network.servedBy());
    }

    /** Contrato US203 (Aircraft) — rotas ativas cujos requisitos uma aeronave com este alcance e lugares cumpre. */
    public Aggregated<List<RouteView>> compatible(double rangeKm, int capacity) {
        if (rangeKm <= 0 || capacity <= 0) {
            throw new IllegalArgumentException("range and capacity must be positive.");
        }
        return queries.search(RouteSearchCriteria.compatibleWith(rangeKm, capacity));
    }

    /** Contrato US210 (Airports) — nº de rotas de cada aeroporto (como origem + como destino), todos os shards. */
    public Aggregated<List<AirportRouteCount>> countsByAirport() {
        Aggregated<List<RouteView>> all = queries.search(RouteSearchCriteria.all());
        Map<String, Long> counts = new TreeMap<>();
        for (RouteView r : all.value()) {
            counts.merge(r.originIata(), 1L, Long::sum);
            counts.merge(r.destinationIata(), 1L, Long::sum);
        }
        List<AirportRouteCount> result = counts.entrySet().stream()
                .map(e -> new AirportRouteCount(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingLong(AirportRouteCount::routeCount).reversed().thenComparing(AirportRouteCount::iataCode))
                .toList();
        return new Aggregated<>(result, all.unavailableReplicas(), all.servedBy());
    }
}
