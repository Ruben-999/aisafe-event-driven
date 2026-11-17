package pt.isep.sidis.aisafe.maintenance.infrastructure;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Identidade desta instância (prefixo {@code aisafe.instance}), por exemplo {@code maintenance-r1}.
 * No A1 incluía a lista estática de pares; no A2 as instâncias só comunicam pelo broker.
 */
@ConfigurationProperties(prefix = "aisafe.instance")
public record InstanceProperties(String id) {

    public InstanceProperties {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("aisafe.instance.id must be configured.");
        }
    }
}
