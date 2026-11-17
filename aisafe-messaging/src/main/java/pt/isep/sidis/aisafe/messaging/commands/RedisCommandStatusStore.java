package pt.isep.sidis.aisafe.messaging.commands;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.Optional;

/**
 * Estado dos comandos no Redis desta instância, com TTL: passado o prazo o Redis apaga-o sozinho (Desenho §5.4).
 * Se o Redis estiver em baixo, não se perde nada de importante: o estado volta a ser desconhecido (404).
 */
public class RedisCommandStatusStore implements CommandStatusStore {

    private static final Logger log = LoggerFactory.getLogger(RedisCommandStatusStore.class);
    private static final String PREFIX = "aisafe:command:";

    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final Duration ttl;

    public RedisCommandStatusStore(StringRedisTemplate redis, ObjectMapper json, Duration ttl) {
        this.redis = redis;
        this.json = json;
        this.ttl = ttl;
    }

    @Override
    public void put(CommandStatus status) {
        try {
            redis.opsForValue().set(PREFIX + status.commandId(), json.writeValueAsString(status), ttl);
        } catch (RuntimeException e) {
            log.warn("Redis unavailable: command status {} not stored ({})", status.commandId(), e.toString());
        }
    }

    @Override
    public Optional<CommandStatus> find(String commandId) {
        try {
            String value = redis.opsForValue().get(PREFIX + commandId);
            return value == null ? Optional.empty() : Optional.of(json.readValue(value, CommandStatus.class));
        } catch (RuntimeException e) {
            log.warn("Redis unavailable: command status {} unknown ({})", commandId, e.toString());
            return Optional.empty();
        }
    }
}
