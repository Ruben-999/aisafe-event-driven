package pt.isep.sidis.aisafe.maintenance.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.maintenance.domain.MaintenanceRecordRepository;
import pt.isep.sidis.aisafe.maintenance.domain.NotFoundException;
import pt.isep.sidis.aisafe.maintenance.domain.RecordSearchCriteria;
import pt.isep.sidis.aisafe.maintenance.infrastructure.InstanceProperties;

import java.util.*;

/**
 * Consultas de registos de manutenção sobre os dados desta instância. Fase 0 do A2: sem fan-out para os pares; na
 * versão final (CQRS) são servidas por uma projeção em MongoDB alimentada por todos os eventos {@code maintenance.*}.
 */
@Service
public class RecordQueryService {

    private final MaintenanceRecordRepository repository;
    private final String replicaId;

    public RecordQueryService(MaintenanceRecordRepository repository, InstanceProperties replica) {
        this.repository = repository;
        this.replicaId = replica.id();
    }

    public Aggregated<RecordView> find(String id) {
        String key = validId(id);
        RecordView view = findLocal(key)
                .orElseThrow(() -> new NotFoundException("Maintenance record '" + key + "'", List.of()));
        return Aggregated.local(view, replicaId);
    }

    /** Pesquisa nesta instância, mais recentes primeiro. */
    public Aggregated<List<RecordView>> search(RecordSearchCriteria criteria) {
        List<RecordView> result = new ArrayList<>(searchLocal(criteria));
        result.sort(Comparator.comparing(RecordView::startDate).reversed().thenComparing(RecordView::id));
        return Aggregated.local(result, replicaId);
    }

    @Transactional(readOnly = true)
    public Optional<RecordView> findLocal(String id) {
        return repository.findById(id).map(RecordView::of);
    }

    @Transactional(readOnly = true)
    public List<RecordView> searchLocal(RecordSearchCriteria criteria) {
        return repository.search(criteria).stream().map(RecordView::of).toList();
    }

    static String validId(String id) {
        try {
            return UUID.fromString(id == null ? "" : id.trim()).toString();
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid maintenance record id (expected a UUID): " + id);
        }
    }
}
