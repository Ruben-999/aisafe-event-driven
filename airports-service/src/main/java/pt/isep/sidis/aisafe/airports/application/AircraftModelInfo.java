package pt.isep.sidis.aisafe.airports.application;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** O que o Airports precisa de um modelo do componente Aircraft ({@code GET /api/aircraft-models/{modelName}}). */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AircraftModelInfo(String modelName, String manufacturer) {}
