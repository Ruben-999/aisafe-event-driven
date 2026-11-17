package pt.isep.sidis.aisafe.aircraft.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftNotFoundException;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftRepository;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftSearchCriteria;
import pt.isep.sidis.aisafe.aircraft.domain.RegistrationNumber;
import pt.isep.sidis.aisafe.aircraft.infrastructure.InstanceProperties;

import java.util.List;

/**
 * Consultas de aeronaves (US103, US104) sobre os dados desta instância. Fase 0 do A2: sem fan-out para os pares;
 * na versão CQRS são servidas por uma projeção em MongoDB alimentada por todos os eventos {@code aircraft.*}.
 */
@Service
public class AircraftQueryService {

    private final AircraftRepository repository;
    private final String replicaId;

    public AircraftQueryService(AircraftRepository repository, InstanceProperties instance) {
        this.repository = repository;
        this.replicaId = instance.id();
    }

    /** US103 — aeronave pela matrícula. */
    @Transactional(readOnly = true)
    public Aggregated<AircraftView> find(String registration) {
        RegistrationNumber reg = new RegistrationNumber(registration);
        AircraftView view = repository.findById(reg).map(AircraftView::of)
                .orElseThrow(() -> new AircraftNotFoundException(reg.value(), List.of()));
        return Aggregated.local(view, replicaId);
    }

    /** US104 — pesquisa, ordenada por matrícula. */
    @Transactional(readOnly = true)
    public Aggregated<List<AircraftView>> search(AircraftSearchCriteria criteria) {
        return Aggregated.local(repository.search(criteria).stream().map(AircraftView::of).toList(), replicaId);
    }
}
