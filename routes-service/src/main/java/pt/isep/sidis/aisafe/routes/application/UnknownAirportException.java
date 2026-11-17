package pt.isep.sidis.aisafe.routes.application;

/** O componente Airports respondeu que o aeroporto não existe (em nenhuma réplica) — 404 nas consultas. */
public class UnknownAirportException extends RuntimeException {
    public UnknownAirportException(String iata) {
        super("Airport " + iata + " does not exist in the Airports component.");
    }
}
