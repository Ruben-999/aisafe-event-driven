package pt.isep.sidis.aisafe.airports.application;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Número de rotas de um aeroporto (como origem + como destino), devolvido pelo Routes em
 * {@code GET /api/routes/stats/by-airport} (contrato em docs/Contratos-API.md).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RouteCount(String iataCode, long routeCount) {}
