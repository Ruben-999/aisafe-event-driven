package pt.isep.sidis.aisafe.aircraft.query;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import pt.isep.sidis.aisafe.aircraft.query.UnicornService.UnicornReport;
import pt.isep.sidis.aisafe.messaging.ConditionalOnQuerySide;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * Cache dos unicorns no Redis desta instância (Desenho §5.4): TTL curto (30 s) porque o humor depende da hora, e
 * invalidação quando chega um evento que o altere. Redis em baixo → calcula sem cache.
 */
@Component
@ConditionalOnQuerySide
public class UnicornCache {

    private static final Logger log = LoggerFactory.getLogger(UnicornCache.class);
    static final String KEY = "unicorns:all";
    static final Duration TTL = Duration.ofSeconds(30);

    private final StringRedisTemplate redis;
    private final ObjectMapper json;

    public UnicornCache(StringRedisTemplate redis, ObjectMapper json) {
        this.redis = redis;
        this.json = json;
    }

    public record Cached(UnicornReport report, boolean hit) {}

    public Cached getOrCompute(Supplier<UnicornReport> compute) {
        try {
            String value = redis.opsForValue().get(KEY);
            if (value != null) return new Cached(json.readValue(value, UnicornReport.class), true);
        } catch (RuntimeException e) {
            log.debug("Redis unavailable, unicorns computed without cache: {}", e.toString());
        }
        UnicornReport fresh = compute.get();
        try {
            redis.opsForValue().set(KEY, json.writeValueAsString(fresh), TTL);
        } catch (RuntimeException e) {
            log.debug("Redis unavailable, unicorns not cached: {}", e.toString());
        }
        return new Cached(fresh, false);
    }

    public void invalidate() {
        try {
            redis.delete(KEY);
        } catch (RuntimeException e) {
            log.debug("Redis unavailable, unicorn cache not invalidated: {}", e.toString());
        }
    }
}
