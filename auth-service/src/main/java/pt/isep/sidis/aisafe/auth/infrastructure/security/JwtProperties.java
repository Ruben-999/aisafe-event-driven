package pt.isep.sidis.aisafe.auth.infrastructure.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/** Configuração do JWT (prefixo {@code aisafe.jwt}). O segredo vem da variável de ambiente JWT_SECRET. */
@ConfigurationProperties(prefix = "aisafe.jwt")
public record JwtProperties(String secret, Duration expiration, String issuer) {

    public JwtProperties {
        if (secret == null || secret.getBytes().length < 32) {
            throw new IllegalArgumentException("aisafe.jwt.secret must have at least 32 bytes (HS256).");
        }
        if (expiration == null) expiration = Duration.ofHours(1);
        if (issuer == null || issuer.isBlank()) issuer = "aisafe-auth";
    }
}
