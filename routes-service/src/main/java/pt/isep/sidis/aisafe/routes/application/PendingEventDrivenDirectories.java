package pt.isep.sidis.aisafe.routes.application;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * Implementação TEMPORÁRIA e permissiva dos ports que dependem de outros serviços (Fase 0 do A2): qualquer
 * aeroporto é dado como operacional (sem coordenadas reais → distância 0) e não há contagens de voos.
 * Será substituída por cópias locais alimentadas por eventos.
 */
// TODO(A2): cópia local alimentada por eventos — ver docs/Eventos.md (airports.airport.*, flightops.flight.*).
@Component
class PendingEventDrivenDirectories implements AirportDirectory, FlightUsageDirectory {

    @Override
    public Optional<AirportInfo> findAirport(String iataCode) {
        return Optional.of(new AirportInfo(iataCode, 0.0, 0.0, "OPERATIONAL"));
    }

    @Override
    public List<RouteFlightCount> flightsByRoute() {
        return List.of();
    }
}
