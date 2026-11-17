package pt.isep.sidis.aisafe.aircraft.domain;

public class AircraftModelAlreadyExistsException extends RuntimeException {

    public AircraftModelAlreadyExistsException(String modelName) {
        super("Aircraft model '" + modelName + "' already exists.");
    }
}
