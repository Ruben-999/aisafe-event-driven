package pt.isep.sidis.aisafe.airports.domain;

public class DuplicateFacilityException extends RuntimeException {

    public DuplicateFacilityException(String type, String identifier) {
        super("Facility of type '" + type + "' with identifier '" + identifier + "' is already registered for this airport.");
    }
}
