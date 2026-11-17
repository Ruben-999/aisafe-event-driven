package pt.isep.sidis.aisafe.maintenance.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.maintenance.domain.MaintenanceRecordRepository;
import pt.isep.sidis.aisafe.maintenance.domain.NotFoundException;
import pt.isep.sidis.aisafe.maintenance.domain.RecordSearchCriteria;
import pt.isep.sidis.aisafe.maintenance.infrastructure.peers.PeerClient;
import pt.isep.sidis.aisafe.maintenance.infrastructure.peers.PeerFanOut;
import pt.isep.sidis.aisafe.maintenance.infrastructure.peers.ReplicaProperties;

import java.util.*;

/**
 * Consultas de registos com <b>reencaminhamento peer-to-peer</b>: registo por id no shard local e, se não estiver,
 * em todos os pares em paralelo; pesquisas (US116, US218, US219 e a base dos relatórios) juntam todos os shards.
 * Se algum par não responder, a resposta é dada na mesma e marcada como parcial (AP).
 */
@Service
public class RecordQueryService {

    private static final Logger log = LoggerFactory.getLogger(RecordQueryService.class);

    private final MaintenanceRecordRepository repository;
    private final PeerClient peerClient;
    private final PeerFanOut fanOut;
    private final String replicaId;

    public RecordQueryService(MaintenanceRecordRepository repository, PeerClient peerClient, PeerFanOut fanOut,
                              ReplicaProperties replica) {
        this.repository = repository;
        this.peerClient = peerClient;
        this.fanOut = fanOut;
        this.replicaId = replica.id();
    }

    public Aggregated<RecordView> find(String id) {
        String key = validId(id);
        Optional<RecordView> local = findLocal(key);
        if (local.isPresent()) {
            return Aggregated.local(local.get(), replicaId);
        }
        var remote = fanOut.askAll("find maintenance record " + key, p -> peerClient.findRecord(p, key).orElse(null));
        RecordView found = remote.responses().values().stream().findFirst()
                .orElseThrow(() -> new NotFoundException("Maintenance record '" + key + "'", remote.unavailable()));
        log.info("Maintenance record {} not stored here; served by peer replica {}", key, found.homeReplica());
        return new Aggregated<>(found, remote.unavailable(), found.homeReplica());
    }

    /** Pesquisa em todos os shards (local ∪ pares), mais recentes primeiro. */
    public Aggregated<List<RecordView>> search(RecordSearchCriteria criteria) {
        Map<String, RecordView> merged = new LinkedHashMap<>();
        searchLocal(criteria).forEach(v -> merged.put(v.id(), v));
        var remote = fanOut.askAll("search maintenance records", p -> peerClient.search(p, criteria));
        remote.responses().values().forEach(list -> list.forEach(v -> merged.putIfAbsent(v.id(), v)));
        List<RecordView> result = new ArrayList<>(merged.values());
        result.sort(Comparator.comparing(RecordView::startDate).reversed().thenComparing(RecordView::id));
        return new Aggregated<>(result, remote.unavailable(), replicaId);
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
