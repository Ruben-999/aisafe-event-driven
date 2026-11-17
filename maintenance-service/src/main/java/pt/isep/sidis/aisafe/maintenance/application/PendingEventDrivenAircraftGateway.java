package pt.isep.sidis.aisafe.maintenance.application;

import org.springframework.stereotype.Component;
import pt.isep.sidis.aisafe.maintenance.application.RemoteData.AircraftInfo;
import pt.isep.sidis.aisafe.maintenance.application.RemoteData.AircraftModelInfo;
import pt.isep.sidis.aisafe.maintenance.application.RemoteData.FlightStats;

import java.util.List;
import java.util.Optional;

/**
 * Implementação TEMPORÁRIA (Fase 0 do A2): aceita qualquer modelo (templates podem ser criados), mas não conhece
 * aeronaves nem voos, por isso abrir manutenção responde 422 até existirem a cópia local e a Saga por eventos.
 */
// TODO(A2): cópia local (aircraft.*, flightops.flight.*) + Saga por coreografia — ver docs/Eventos.md e Desenho §6.6.
@Component
class PendingEventDrivenAircraftGateway implements AircraftGateway {

    @Override
    public Optional<AircraftInfo> findAircraft(String registration) {
        return Optional.empty();
    }

    @Override
    public Optional<AircraftModelInfo> findAircraftModel(String modelName) {
        return Optional.of(new AircraftModelInfo(modelName, null));
    }

    @Override
    public AircraftInfo changeAircraftStatus(String registration, String status, Long version) {
        throw new DependencyUnavailableException("Aircraft", "the event-driven Saga is not implemented yet");
    }

    @Override
    public List<AircraftInfo> fleet() {
        return List.of();
    }

    @Override
    public List<FlightStats> flightStatsByAircraft() {
        return List.of();
    }
}
