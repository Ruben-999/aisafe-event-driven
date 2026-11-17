package pt.isep.sidis.aisafe.flightops.application;

import pt.isep.sidis.aisafe.flightops.application.RemoteData.AircraftInfo;
import pt.isep.sidis.aisafe.flightops.application.RemoteData.AircraftModelInfo;
import pt.isep.sidis.aisafe.flightops.application.RemoteData.AirportInfo;
import pt.isep.sidis.aisafe.flightops.application.RemoteData.RouteInfo;

import java.util.Optional;

/**
 * Port: dados de outros serviços que o Flight Ops precisa para validar um voo (US212). No A1 eram GETs síncronos
 * ao Aircraft, Routes e Airports; no A2 passam a cópias locais no lado de escrita, alimentadas pelos eventos
 * {@code aircraft.*}, {@code routes.route.*} e {@code airports.airport.*}.
 */
public interface FlightReferenceData {

    Optional<AircraftInfo> findAircraft(String registration);

    Optional<AircraftModelInfo> findAircraftModel(String modelName);

    Optional<RouteInfo> findRoute(String routeId);

    Optional<AirportInfo> findAirport(String iata);
}
