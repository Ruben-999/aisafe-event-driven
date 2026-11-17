package pt.isep.sidis.aisafe.flightops.application;

import org.springframework.stereotype.Component;
import pt.isep.sidis.aisafe.flightops.application.RemoteData.AircraftInfo;
import pt.isep.sidis.aisafe.flightops.application.RemoteData.AircraftModelInfo;
import pt.isep.sidis.aisafe.flightops.application.RemoteData.AirportInfo;
import pt.isep.sidis.aisafe.flightops.application.RemoteData.RouteInfo;

import java.util.Optional;

/**
 * Implementação TEMPORÁRIA (Fase 0 do A2): ainda não há cópias locais, por isso nenhuma referência é conhecida e
 * a criação de voos responde 404 até os consumidores de eventos existirem.
 */
// TODO(A2): cópias locais alimentadas por eventos — ver docs/Eventos.md (aircraft.*, routes.route.*, airports.airport.*).
@Component
class PendingEventDrivenReferenceData implements FlightReferenceData {

    @Override
    public Optional<AircraftInfo> findAircraft(String registration) {
        return Optional.empty();
    }

    @Override
    public Optional<AircraftModelInfo> findAircraftModel(String modelName) {
        return Optional.empty();
    }

    @Override
    public Optional<RouteInfo> findRoute(String routeId) {
        return Optional.empty();
    }

    @Override
    public Optional<AirportInfo> findAirport(String iata) {
        return Optional.empty();
    }
}
