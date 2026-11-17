package pt.isep.sidis.aisafe.auth.infrastructure.peers;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

/**
 * Configuração da réplica (prefixo {@code aisafe.replica}).
 * A lista de pares é estática (sem registo de serviços central, que seria um SPOF).
 */
@ConfigurationProperties(prefix = "aisafe.replica")
public record ReplicaProperties(String id, List<String> peers, String serviceKey,
                                Duration connectTimeout, Duration readTimeout, Duration syncInterval) {

    public ReplicaProperties {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("aisafe.replica.id must be configured.");
        }
        peers = peers == null ? List.of() : peers.stream().map(String::trim).filter(p -> !p.isEmpty()).toList();
        if (connectTimeout == null) connectTimeout = Duration.ofSeconds(2);
        if (readTimeout == null) readTimeout = Duration.ofSeconds(3);
        if (syncInterval == null) syncInterval = Duration.ofSeconds(60);
    }
}
