package pt.isep.sidis.aisafe.routes.domain;

/**
 * Filtros de pesquisa de rotas (todos opcionais; null = sem filtro):
 * {@code origin}/{@code destination} (US114), {@code airport} = origem OU destino (US209/US210),
 * {@code activeOnly} (rede ativa: US214–US216), {@code maxRangeKm}/{@code maxCapacity} = rotas cujos requisitos
 * mínimos uma aeronave com esse alcance e lugares cumpre (US203).
 */
public record RouteSearchCriteria(String origin, String destination, String airport, boolean activeOnly,
                                  Double maxRangeKm, Integer maxCapacity) {

    public RouteSearchCriteria {
        origin = iata(origin);
        destination = iata(destination);
        airport = iata(airport);
    }

    public static RouteSearchCriteria all() {
        return new RouteSearchCriteria(null, null, null, false, null, null);
    }

    public static RouteSearchCriteria activeNetwork() {
        return new RouteSearchCriteria(null, null, null, true, null, null);
    }

    public static RouteSearchCriteria between(String origin, String destination) {
        return new RouteSearchCriteria(origin, destination, null, false, null, null);
    }

    public static RouteSearchCriteria touching(String airport) {
        return new RouteSearchCriteria(null, null, airport, false, null, null);
    }

    public static RouteSearchCriteria compatibleWith(double rangeKm, int capacity) {
        return new RouteSearchCriteria(null, null, null, true, rangeKm, capacity);
    }

    private static String iata(String code) {
        return code == null || code.isBlank() ? null : new IataCode(code).value();
    }
}
