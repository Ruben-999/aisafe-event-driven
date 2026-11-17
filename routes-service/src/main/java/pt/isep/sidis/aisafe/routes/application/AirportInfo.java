package pt.isep.sidis.aisafe.routes.application;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * O que o Routes lê do componente Airports ({@code GET /api/airports/{iata}}, contrato em docs/Contratos-API.md):
 * coordenadas para a distância e estado operacional. Os restantes campos são ignorados.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AirportInfo(String iataCode, Double latitude, Double longitude, String status) {

    public boolean operational() {
        return "OPERATIONAL".equalsIgnoreCase(status);
    }
}
