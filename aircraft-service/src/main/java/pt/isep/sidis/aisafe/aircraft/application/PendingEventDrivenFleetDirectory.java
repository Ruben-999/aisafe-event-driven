package pt.isep.sidis.aisafe.aircraft.application;

import org.springframework.stereotype.Component;

import java.util.List;

/** Implementação TEMPORÁRIA (Fase 0 do A2): ainda sem projeções de rotas nem de voos. */
// TODO(A2): projeções locais alimentadas por eventos — ver docs/Eventos.md (routes.route.*, flightops.flight.*).
@Component
class PendingEventDrivenFleetDirectory implements FleetDirectory {

    @Override
    public List<RouteSummary> compatibleRoutes(double range, int capacity) {
        return List.of();
    }

    @Override
    public List<FlightStats> flightStatsByAircraft() {
        return List.of();
    }
}
