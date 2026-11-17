package pt.isep.sidis.aisafe.aircraft.application;

import java.util.List;

/**
 * Port: dados de outros serviços usados nos relatórios da frota (US204 rotas compatíveis, US206 horas de operação).
 * No A1 eram GETs síncronos ao Routes e ao Flight Ops; no A2 passam a projeções locais dos eventos
 * {@code routes.route.*} e {@code flightops.flight.*}.
 */
public interface FleetDirectory {

    List<RouteSummary> compatibleRoutes(double range, int capacity);

    List<FlightStats> flightStatsByAircraft();
}
