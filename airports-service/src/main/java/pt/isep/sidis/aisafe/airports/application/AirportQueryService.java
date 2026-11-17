package pt.isep.sidis.aisafe.airports.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.airports.domain.AirportNotFoundException;
import pt.isep.sidis.aisafe.airports.domain.AirportRepository;
import pt.isep.sidis.aisafe.airports.domain.AirportSearchCriteria;
import pt.isep.sidis.aisafe.airports.domain.IataCode;
import pt.isep.sidis.aisafe.airports.infrastructure.InstanceProperties;

import java.util.Comparator;
import java.util.List;

/**
 * Consultas de aeroportos (US107, US108) sobre os dados desta instância.
 *
 * <p>Fase 0 do A2: o fan-out síncrono para os pares (A1) foi retirado. Na versão final (CQRS) as leituras são
 * servidas por uma projeção em MongoDB que cada instância monta a partir de <b>todos</b> os eventos
 * {@code airports.airport.*}, por isso qualquer instância responde a qualquer leitura.</p>
 */
@Service
public class AirportQueryService {

    private final AirportRepository repository;
    private final String replicaId;

    public AirportQueryService(AirportRepository repository, InstanceProperties instance) {
        this.repository = repository;
        this.replicaId = instance.id();
    }

    /** US107 — aeroporto pelo código IATA. */
    @Transactional(readOnly = true)
    public Aggregated<AirportView> find(String iata) {
        IataCode code = new IataCode(iata);
        AirportView view = repository.findById(code).map(AirportView::of)
                .orElseThrow(() -> new AirportNotFoundException(code.value(), List.of()));
        return Aggregated.local(view, replicaId);
    }

    /** US108 — pesquisa, ordenada por código IATA. */
    @Transactional(readOnly = true)
    public Aggregated<List<AirportView>> search(AirportSearchCriteria criteria) {
        List<AirportView> result = repository.search(criteria).stream().map(AirportView::of)
                .sorted(Comparator.comparing(AirportView::iataCode)).toList();
        return Aggregated.local(result, replicaId);
    }
}
