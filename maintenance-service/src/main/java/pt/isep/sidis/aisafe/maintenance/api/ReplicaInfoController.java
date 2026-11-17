package pt.isep.sidis.aisafe.maintenance.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import pt.isep.sidis.aisafe.maintenance.domain.MaintenanceRecordRepository;
import pt.isep.sidis.aisafe.maintenance.domain.MaintenanceTemplateRepository;
import pt.isep.sidis.aisafe.maintenance.infrastructure.peers.PeerFanOut;
import pt.isep.sidis.aisafe.maintenance.infrastructure.peers.ReplicaProperties;

import java.util.Map;

/** Estado desta réplica (para a demonstração): registos no shard local, templates replicados e circuit breakers. */
@Tag(name = "Replica")
@RestController
public class ReplicaInfoController {

    private final ReplicaProperties replica;
    private final PeerFanOut fanOut;
    private final MaintenanceRecordRepository records;
    private final MaintenanceTemplateRepository templates;

    public ReplicaInfoController(ReplicaProperties replica, PeerFanOut fanOut, MaintenanceRecordRepository records,
                                 MaintenanceTemplateRepository templates) {
        this.replica = replica;
        this.fanOut = fanOut;
        this.records = records;
        this.templates = templates;
    }

    @Operation(summary = "Replica id, local shard size, replicated templates and circuit breaker state of each peer")
    @GetMapping("/api/replica")
    public Map<String, Object> info() {
        return Map.of("replicaId", replica.id(), "localRecords", records.count(), "templates", templates.count(),
                "peers", fanOut.circuitStates());
    }
}
