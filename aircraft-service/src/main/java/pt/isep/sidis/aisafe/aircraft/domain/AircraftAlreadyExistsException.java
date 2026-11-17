package pt.isep.sidis.aisafe.aircraft.domain;

public class AircraftAlreadyExistsException extends RuntimeException {

    public AircraftAlreadyExistsException(String registrationNumber, String where) {
        super("Aircraft with registration number '" + registrationNumber + "' already exists (" + where + ").");
    }
}
