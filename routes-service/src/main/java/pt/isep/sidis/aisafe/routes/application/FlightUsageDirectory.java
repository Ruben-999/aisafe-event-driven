package pt.isep.sidis.aisafe.routes.application;

import java.util.List;

/**
 * Port: número de voos agendados por rota (US214, ordenação por popularidade). No A1 era o endpoint
 * {@code stats/by-route} do Flight Ops; no A2 passa a ser uma projeção local dos eventos {@code flightops.flight.*}.
 */
public interface FlightUsageDirectory {

    List<RouteFlightCount> flightsByRoute();
}
