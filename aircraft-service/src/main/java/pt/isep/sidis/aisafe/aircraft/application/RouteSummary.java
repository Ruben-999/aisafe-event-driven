package pt.isep.sidis.aisafe.aircraft.application;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Rota tal como é devolvida pelo componente Routes em {@code GET /api/routes/compatible} (contrato em
 * docs/Contratos-API.md). Campos desconhecidos são ignorados, para o contrato poder crescer sem partir isto.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RouteSummary(String id, String originIata, String destinationIata, Double distanceKm,
                           Integer estimatedFlightTimeMinutes, Double minimumRangeKm, Integer minimumCapacity,
                           String status) {}
