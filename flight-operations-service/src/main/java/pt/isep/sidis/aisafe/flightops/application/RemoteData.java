package pt.isep.sidis.aisafe.flightops.application;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * O que o Flight Ops lê de outros componentes (contratos em docs/Contratos-API.md). Os campos não usados são
 * ignorados, por isso o componente remoto pode acrescentar campos sem partir nada.
 */
public final class RemoteData {

    private RemoteData() {}

    /** Aircraft {@code GET /api/aircrafts/{reg}}. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AircraftInfo(String registrationNumber, String modelName, Integer seatingCapacity, String status) {

        public boolean available() { return "AVAILABLE".equalsIgnoreCase(status); }
    }

    /** Aircraft {@code GET /api/aircraft-models/{name}} — o alcance é do modelo. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AircraftModelInfo(String modelName, String manufacturer, Double maximumRange) {}

    /** Routes {@code GET /api/routes/{id}}. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RouteInfo(String id, String originIata, String destinationIata, Integer estimatedFlightTimeMinutes,
                            Double minimumRangeKm, Integer minimumCapacity, String status) {

        public boolean active() { return "ACTIVE".equalsIgnoreCase(status); }
    }

    /** Airports {@code GET /api/airports/{iata}}. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AirportInfo(String iataCode, String status, List<CertifiedModel> certifiedModels) {

        public boolean operational() { return "OPERATIONAL".equalsIgnoreCase(status); }

        public boolean certifies(String modelName) {
            return certifiedModels != null && certifiedModels.stream()
                    .anyMatch(m -> m.modelName() != null && m.modelName().equalsIgnoreCase(modelName));
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CertifiedModel(String manufacturer, String modelName) {}
}
