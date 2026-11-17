package pt.isep.sidis.aisafe.airports.application;

import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Implementação TEMPORÁRIA e permissiva dos ports que dependem de outros serviços (Fase 0 do A2): aceita qualquer
 * modelo e não conhece rotas. Será substituída por cópias locais alimentadas por eventos.
 */
// TODO(A2): cópia local alimentada por eventos — ver docs/Eventos.md (aircraft.model.*, routes.route.*).
@Component
class PendingEventDrivenDirectories implements AircraftModelDirectory, RouteCountDirectory {

    @Override
    public void requireModel(String modelName, String manufacturer) {
        // temporário: sem cópia local dos modelos, aceita
    }

    @Override
    public Map<String, Long> routeCountsByAirport() {
        return Map.of();
    }
}
