package pt.isep.sidis.aisafe.maintenance.application;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * O que o Maintenance lê de outros componentes (contratos em docs/Contratos-API.md). Os campos não usados são
 * ignorados, por isso o componente remoto pode acrescentar campos sem partir nada.
 */
public final class RemoteData {

    private RemoteData() {}

    /** Aircraft {@code GET /api/aircrafts/{reg}} e lista da frota. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AircraftInfo(String registrationNumber, String modelName, String status, Long version) {

        public boolean underMaintenance() { return "UNDER_MAINTENANCE".equalsIgnoreCase(status); }

        /** Uma aeronave em voo ou inativa não pode iniciar uma manutenção. */
        public boolean canStartMaintenance() {
            return "AVAILABLE".equalsIgnoreCase(status) || underMaintenance();
        }
    }

    /** Aircraft {@code GET /api/aircraft-models/{name}}. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AircraftModelInfo(String modelName, String manufacturer) {}

    /** Flight Ops {@code GET /api/scheduled-flights/stats/by-aircraft}. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record FlightStats(String aircraftRegistration, long flights, long totalMinutes) {

        public double flightHours() { return totalMinutes / 60.0; }
    }
}
