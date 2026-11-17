package pt.isep.sidis.aisafe.airports.domain;

public class InvalidStatusTransitionException extends RuntimeException {

    public InvalidStatusTransitionException(AirportState from, AirportState to) {
        super("Cannot change airport status from " + from + " to " + to + ".");
    }
}
