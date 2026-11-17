package pt.isep.sidis.aisafe.aircraft.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import pt.isep.sidis.aisafe.aircraft.query.UnicornCache;
import pt.isep.sidis.aisafe.aircraft.query.UnicornService;
import pt.isep.sidis.aisafe.aircraft.query.UnicornService.UnicornReport;
import pt.isep.sidis.aisafe.messaging.ConditionalOnQuerySide;

/**
 * {@code GET /api/v2/unicorns} — humor dos aviões (enunciado). Versão {@code v2} porque é uma vista nova sobre recursos
 * que já existem, sem partir a {@code v1}. Só existe no lado de leitura; {@code X-Cache: HIT|MISS} mostra se veio do
 * Redis.
 */
@Tag(name = "Unicorns", description = "Mood of the airplanes (read-only CQRS view across 3 contexts)")
@RestController
@ConditionalOnQuerySide
public class UnicornController {

    private final UnicornService unicorns;
    private final UnicornCache cache;

    public UnicornController(UnicornService unicorns, UnicornCache cache) {
        this.unicorns = unicorns;
        this.cache = cache;
    }

    @Operation(summary = "Mood of every airplane, computed now from the aircraft, maintenance and flight projections (cached 30 s)")
    @GetMapping("/api/v2/unicorns")
    public ResponseEntity<UnicornReport> unicorns() {
        UnicornCache.Cached result = cache.getOrCompute(unicorns::compute);
        return ResponseEntity.ok().header("X-Cache", result.hit() ? "HIT" : "MISS").body(result.report());
    }
}
