package pt.isep.sidis.aisafe.routes.application;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Nº de voos agendados por rota, devolvido pelo Flight Ops em {@code GET /api/scheduled-flights/stats/by-route}
 * (contrato em docs/Contratos-API.md). Usado na popularidade das rotas (US214).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RouteFlightCount(String routeId, long flights) {}
