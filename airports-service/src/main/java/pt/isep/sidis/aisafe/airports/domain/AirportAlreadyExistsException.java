package pt.isep.sidis.aisafe.airports.domain;

public class AirportAlreadyExistsException extends RuntimeException {

    public AirportAlreadyExistsException(String iataCode, String where) {
        super("Airport with IATA code '" + iataCode + "' already exists (" + where + ").");
    }
}
