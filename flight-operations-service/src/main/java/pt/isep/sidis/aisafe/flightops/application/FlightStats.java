package pt.isep.sidis.aisafe.flightops.application;

/** Contratos de estatísticas (docs/Contratos-API.md §4), usados pelo Aircraft, Maintenance e Routes. */
public final class FlightStats {

    private FlightStats() {}

    /** {@code GET /api/scheduled-flights/stats/by-aircraft} — Aircraft (US204, US206) e Maintenance (US222). */
    public record ByAircraft(String aircraftRegistration, long flights, long totalMinutes) {}

    /** {@code GET /api/scheduled-flights/stats/by-route} — Routes (US214, popularidade). */
    public record ByRoute(String routeId, long flights) {}
}
