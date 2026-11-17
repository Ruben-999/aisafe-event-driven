package pt.isep.sidis.aisafe.routes.application;

import java.util.Optional;

/**
 * Port: o que o Routes sabe dos aeroportos (coordenadas e estado, US110/US209/US216). No A1 era um GET síncrono ao
 * Airports; no A2 passa a ser uma cópia local alimentada pelos eventos {@code airports.airport.*}.
 */
public interface AirportDirectory {

    Optional<AirportInfo> findAirport(String iataCode);
}
