package pt.isep.sidis.aisafe.aircraft.domain;

/** Critérios da pesquisa de aeronaves (US104). Campos nulos = sem filtro. */
public record AircraftSearchCriteria(String modelName, AircraftStatus status, Integer year) {

    public AircraftSearchCriteria {
        modelName = modelName == null || modelName.isBlank() ? null : modelName.trim();
        if (year != null && (year < 1900 || year > 2100)) {
            throw new IllegalArgumentException("Invalid manufacturing year: " + year + ".");
        }
    }

    public static AircraftSearchCriteria of(String modelName, String status, Integer year) {
        return new AircraftSearchCriteria(modelName,
                status == null || status.isBlank() ? null : AircraftStatus.parse(status), year);
    }

    public static AircraftSearchCriteria all() {
        return new AircraftSearchCriteria(null, null, null);
    }
}
