package pt.isep.sidis.aisafe.maintenance.query;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import pt.isep.sidis.aisafe.maintenance.application.ReportService.AlertReport;
import pt.isep.sidis.aisafe.messaging.ConditionalOnQuerySide;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Cache dos alertas de manutenção (US222) no Redis desta instância (Desenho §5.4). Os alertas <b>dependem da hora
 * atual</b> ("vencida há N dias"), por isso não podem ser só uma projeção: são calculados na leitura a partir das
 * projeções e guardados com TTL curto (30 s); um evento que os altere apaga a entrada. Redis em baixo → calcula
 * sem cache.
 */
@Component
@ConditionalOnQuerySide
public class AlertCache {

    private static final Logger log = LoggerFactory.getLogger(AlertCache.class);
    static final String KEY = "maintenance:alerts";

    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final Duration ttl;

    public AlertCache(StringRedisTemplate redis, ObjectMapper json,
                      @Value("${aisafe.maintenance.alerts-cache-ttl:30s}") Duration ttl) {
        this.redis = redis;
        this.json = json;
        this.ttl = ttl;
    }

    /** Devolve a versão em cache ou calcula, guarda e devolve. O booleano diz se veio da cache. */
    public Cached getOrCompute(Supplier<AlertReport> compute) {
        Optional<AlertReport> hit = read();
        if (hit.isPresent()) return new Cached(hit.get(), true);
        AlertReport fresh = compute.get();
        try {
            redis.opsForValue().set(KEY, json.writeValueAsString(fresh), ttl);
        } catch (RuntimeException e) {
            log.warn("Redis unavailable, alerts not cached: {}", e.toString());
        }
        return new Cached(fresh, false);
    }

    public record Cached(AlertReport report, boolean fromCache) {}

    public void invalidate() {
        try {
            redis.delete(KEY);
        } catch (RuntimeException e) {
            log.debug("Redis unavailable, cache not invalidated: {}", e.toString());
        }
    }

    private Optional<AlertReport> read() {
        try {
            String value = redis.opsForValue().get(KEY);
            return value == null ? Optional.empty() : Optional.of(json.readValue(value, AlertReport.class));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }
}
