package pt.isep.sidis.aisafe.routes.application;

/**
 * Port do lado de leitura: que aeroportos existem (US209 e US216 respondem 404 a um aeroporto desconhecido). É uma
 * projeção local de {@code airports.airport.*} no MongoDB — no A1 era um GET síncrono ao Airports.
 */
public interface AirportCatalog {

    boolean exists(String iataCode);
}
