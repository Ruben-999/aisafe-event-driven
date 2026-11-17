package pt.isep.sidis.aisafe.flightops.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.flightops.domain.NotFoundException;
import pt.isep.sidis.aisafe.flightops.domain.ScheduledFlightRepository;
import pt.isep.sidis.aisafe.flightops.infrastructure.InstanceProperties;

import java.util.List;
import java.util.UUID;

/**
 * Consultas de voos (voo por id, US213 voos de uma aeronave) sobre os dados desta instância.
 *
 * <p>Fase 0 do A2: o fan-out síncrono para os pares (A1) foi retirado. Na versão final (CQRS) estas leituras são
 * servidas pelas instâncias {@code query} a partir de uma projeção em MongoDB montada com <b>todos</b> os eventos
 * {@code flightops.flight.*}.</p>
 */
@Service
public class FlightQueryService {

    private final ScheduledFlightRepository repository;
    private final String replicaId;

    public FlightQueryService(ScheduledFlightRepository repository, InstanceProperties instance) {
        this.repository = repository;
        this.replicaId = instance.id();
    }

    @Transactional(readOnly = true)
    public Aggregated<FlightView> find(String id) {
        String key = validId(id);
        FlightView view = repository.findById(key).map(FlightView::of)
                .orElseThrow(() -> new NotFoundException("Scheduled flight '" + key + "'", List.of()));
        return Aggregated.local(view, replicaId);
    }

    /** Voos de uma aeronave, por ordem de partida. */
    @Transactional(readOnly = true)
    public Aggregated<List<FlightView>> byAircraft(String registration) {
        List<FlightView> result = repository.findByAircraftRegistrationOrderByScheduleDateAscScheduleTimeAsc(normalize(registration))
                .stream().map(FlightView::of).toList();
        return Aggregated.local(result, replicaId);
    }

    static String normalize(String registration) {
        if (registration == null || registration.isBlank()) {
            throw new IllegalArgumentException("Aircraft registration is required.");
        }
        return registration.trim().toUpperCase();
    }

    static String validId(String id) {
        try {
            return UUID.fromString(id == null ? "" : id.trim()).toString();
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid scheduled flight id (expected a UUID): " + id);
        }
    }
}
