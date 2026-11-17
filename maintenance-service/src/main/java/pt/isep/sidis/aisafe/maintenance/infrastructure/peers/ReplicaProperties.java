package pt.isep.sidis.aisafe.maintenance.infrastructure.peers;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

/**
 * Configuração da réplica (prefixo {@code aisafe.replica}). A lista de pares é estática: um registo de
 * serviços central (tipo Eureka) seria mais um ponto único de falha.
 *
 * @param failureThreshold falhas seguidas a um par até o circuit breaker abrir
 * @param openDuration     tempo durante o qual um par com o circuito aberto não é contactado
 */
@ConfigurationProperties(prefix = "aisafe.replica")
public record ReplicaProperties(String id, List<String> peers, String serviceKey,
                                Duration connectTimeout, Duration readTimeout, Duration syncInterval,
                                Integer failureThreshold, Duration openDuration) {

    public ReplicaProperties {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("aisafe.replica.id must be configured.");
        }
        peers = peers == null ? List.of() : peers.stream().map(String::trim).filter(p -> !p.isEmpty())
                .map(p -> p.endsWith("/") ? p.substring(0, p.length() - 1) : p).toList();
        if (connectTimeout == null) connectTimeout = Duration.ofSeconds(1);
        if (readTimeout == null) readTimeout = Duration.ofSeconds(2);
        if (syncInterval == null) syncInterval = Duration.ofSeconds(60);
        if (failureThreshold == null) failureThreshold = 3;
        if (openDuration == null) openDuration = Duration.ofSeconds(15);
    }
}
