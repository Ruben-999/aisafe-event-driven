package pt.isep.sidis.aisafe.aircraft.application;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Estatística de voos de uma aeronave, devolvida pelo Flight Ops em
 * {@code GET /api/scheduled-flights/stats/by-aircraft} (contrato em docs/Contratos-API.md).
 *
 * @param flights      número de voos agendados (atribuições) da aeronave
 * @param totalMinutes soma das durações estimadas desses voos
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record FlightStats(String aircraftRegistration, long flights, long totalMinutes) {}
