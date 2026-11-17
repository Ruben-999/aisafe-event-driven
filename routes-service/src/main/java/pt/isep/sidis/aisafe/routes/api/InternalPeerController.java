package pt.isep.sidis.aisafe.routes.api;

import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import pt.isep.sidis.aisafe.routes.application.HistoryView;
import pt.isep.sidis.aisafe.routes.application.RouteCommandService;
import pt.isep.sidis.aisafe.routes.application.RouteQueryService;
import pt.isep.sidis.aisafe.routes.application.RouteUpdate;
import pt.isep.sidis.aisafe.routes.application.RouteView;
import pt.isep.sidis.aisafe.routes.domain.RouteId;
import pt.isep.sidis.aisafe.routes.domain.RouteSearchCriteria;

import java.util.List;

/**
 * API interna, usada só entre réplicas do Routes (papel SERVICE: certificado mTLS, ou chave de serviço sem TLS).
 * Responde <b>apenas com os dados deste shard</b> e nunca reencaminha — não há ciclos (r1 → r2 → r1).
 */
@Hidden
@RestController
@RequestMapping("/internal/routes")
public class InternalPeerController {

    private final RouteQueryService queries;
    private final RouteCommandService commands;

    public InternalPeerController(RouteQueryService queries, RouteCommandService commands) {
        this.queries = queries;
        this.commands = commands;
    }

    @GetMapping("/{id}")
    public ResponseEntity<RouteView> local(@PathVariable String id) {
        return ResponseEntity.of(queries.findLocal(new RouteId(id)));
    }

    @GetMapping("/{id}/history")
    public ResponseEntity<List<HistoryView>> localHistory(@PathVariable String id) {
        return ResponseEntity.of(queries.historyLocal(new RouteId(id)));
    }

    @GetMapping
    public List<RouteView> localSearch(@RequestParam(required = false) String origin,
                                       @RequestParam(required = false) String destination,
                                       @RequestParam(required = false) String airport,
                                       @RequestParam(defaultValue = "false") boolean activeOnly,
                                       @RequestParam(required = false) Double maxRangeKm,
                                       @RequestParam(required = false) Integer maxCapacity) {
        return queries.searchLocal(new RouteSearchCriteria(origin, destination, airport, activeOnly, maxRangeKm, maxCapacity));
    }

    /** Alteração reencaminhada por um par: aplica-se só se a rota estiver neste shard (404 caso contrário). */
    @PatchMapping("/{id}")
    public ResponseEntity<RouteView> update(@PathVariable String id, @RequestBody RouteUpdate update) {
        return ResponseEntity.of(commands.updateLocally(new RouteId(id), update));
    }
}
