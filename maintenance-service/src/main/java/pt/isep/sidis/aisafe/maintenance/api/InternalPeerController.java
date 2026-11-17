package pt.isep.sidis.aisafe.maintenance.api;

import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import pt.isep.sidis.aisafe.maintenance.application.*;
import pt.isep.sidis.aisafe.maintenance.domain.ComponentCategory;
import pt.isep.sidis.aisafe.maintenance.domain.RecordSearchCriteria;
import pt.isep.sidis.aisafe.maintenance.domain.RecordStatus;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * API interna, usada só entre réplicas do Maintenance (papel SERVICE: certificado mTLS, ou chave de serviço sem TLS).
 * Registos: responde <b>apenas com os dados deste shard</b> e nunca reencaminha (sem ciclos); executa comandos se for a
 * dona. Templates: estado completo e receção de estados replicados.
 */
@Hidden
@RestController
@RequestMapping("/internal")
public class InternalPeerController {

    private final RecordQueryService queries;
    private final RecordCommandService commands;
    private final TemplateReplicationService replication;

    public InternalPeerController(RecordQueryService queries, RecordCommandService commands,
                                  TemplateReplicationService replication) {
        this.queries = queries;
        this.commands = commands;
        this.replication = replication;
    }

    @GetMapping("/maintenance-records/{id}")
    public ResponseEntity<RecordView> localRecord(@PathVariable String id) {
        return ResponseEntity.of(queries.findLocal(id));
    }

    @GetMapping("/maintenance-records")
    public List<RecordView> localSearch(@RequestParam(required = false) String aircraft,
                                        @RequestParam(required = false) String component,
                                        @RequestParam(required = false) String status,
                                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return queries.searchLocal(new RecordSearchCriteria(aircraft,
                component == null ? null : ComponentCategory.parse(component),
                status == null ? null : RecordStatus.parse(status), from, to));
    }

    /** Comando reencaminhado por um par: executa-se só se o registo estiver neste shard (404 caso contrário). */
    @PostMapping("/maintenance-records/{id}/commands")
    public ResponseEntity<CommandResult> execute(@PathVariable String id, @RequestBody RecordCommand command) {
        return ResponseEntity.of(commands.executeLocally(id, command));
    }

    @GetMapping("/maintenance-templates")
    public List<TemplateState> templates() {
        return replication.snapshot();
    }

    @PutMapping("/maintenance-templates/{id}")
    public Map<String, String> receiveTemplate(@PathVariable String id, @RequestBody TemplateState state) {
        if (!id.equals(state.id())) {
            throw new IllegalArgumentException("Path id does not match body id.");
        }
        return Map.of("result", replication.apply(state).name());
    }
}
