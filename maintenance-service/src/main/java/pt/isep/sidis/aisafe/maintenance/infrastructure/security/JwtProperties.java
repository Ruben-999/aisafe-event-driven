package pt.isep.sidis.aisafe.maintenance.infrastructure.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuração do JWT (prefixo {@code aisafe.jwt}). O segredo (JWT_SECRET) é o mesmo em todos os componentes:
 * o Maintenance só valida tokens emitidos pelo Auth, nunca os emite.
 */
@ConfigurationProperties(prefix = "aisafe.jwt")
public record JwtProperties(String secret, String issuer) {

    public JwtProperties {
        if (secret == null || secret.getBytes().length < 32) {
            throw new IllegalArgumentException("aisafe.jwt.secret must have at least 32 bytes (HS256).");
        }
        if (issuer == null || issuer.isBlank()) issuer = "aisafe-auth";
    }
}
