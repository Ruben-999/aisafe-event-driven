package pt.isep.sidis.aisafe.flightops.api;

import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import pt.isep.sidis.aisafe.flightops.application.FlightQueryService;
import pt.isep.sidis.aisafe.flightops.application.FlightStats;
import pt.isep.sidis.aisafe.flightops.application.FlightStatsService;
import pt.isep.sidis.aisafe.flightops.application.FlightView;

import java.util.List;

/**
 * API interna entre réplicas do Flight Ops (papel SERVICE: mTLS ou chave de serviço). Responde só com os dados do
 * shard local e nunca reencaminha — é o que impede ciclos entre réplicas.
 */
@Hidden
@RestController
@RequestMapping("/internal/scheduled-flights")
public class InternalPeerController {

    private final FlightQueryService queries;
    private final FlightStatsService stats;

    public InternalPeerController(FlightQueryService queries, FlightStatsService stats) {
        this.queries = queries;
        this.stats = stats;
    }

    @GetMapping("/{id}")
    public ResponseEntity<FlightView> get(@PathVariable String id) {
        return queries.findLocal(id).map(ResponseEntity::ok).orElse(ResponseEntity.notFound().build());
    }

    @GetMapping
    public List<FlightView> byAircraft(@RequestParam String aircraft) {
        return queries.localByAircraft(aircraft);
    }

    @GetMapping("/stats/by-aircraft")
    public List<FlightStats.ByAircraft> statsByAircraft() {
        return stats.localByAircraft();
    }

    @GetMapping("/stats/by-route")
    public List<FlightStats.ByRoute> statsByRoute() {
        return stats.localByRoute();
    }
}
