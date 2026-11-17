package pt.isep.sidis.aisafe.aircraft.domain;

public class AircraftModelNotFoundException extends RuntimeException {

    public AircraftModelNotFoundException(String modelName) {
        super("Aircraft model '" + modelName + "' not found.");
    }
}
