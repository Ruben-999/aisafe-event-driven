package pt.isep.sidis.aisafe.maintenance;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;

/** Gera JWT como os do componente Auth (mesmo segredo dos testes), para testar o RBAC sem o Auth a correr. */
public final class TestTokens {

    public static final String SECRET = "test-jwt-secret-with-at-least-32-bytes-0123456789";

    private TestTokens() {}

    public static String bearer(String username, String role) {
        return "Bearer " + token(username, role, SECRET, Instant.now().plusSeconds(3600));
    }

    public static String token(String username, String role, String secret, Instant expiresAt) {
        return Jwts.builder()
                .issuer("aisafe-auth")
                .subject(username)
                .claim("role", role)
                .issuedAt(new Date())
                .expiration(Date.from(expiresAt))
                .signWith(Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8)))
                .compact();
    }
}
