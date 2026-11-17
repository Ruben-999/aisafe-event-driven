package pt.isep.sidis.aisafe.airports.application;

import java.util.Map;

/**
 * Port: número de rotas por aeroporto (US210). No A1 era o endpoint {@code stats/by-airport} do Routes; no A2 passa
 * a ser uma projeção local alimentada pelos eventos {@code routes.route.*}.
 */
public interface RouteCountDirectory {

    /** Código IATA (maiúsculas) → número de rotas em que aparece como origem ou destino. */
    Map<String, Long> routeCountsByAirport();
}
