package pt.isep.sidis.aisafe.auth.infrastructure.security;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtTokenProviderTest {

    private static final String SECRET = "test-jwt-secret-with-at-least-32-bytes-0123456789";
    private static final Instant NOW = Instant.parse("2026-09-28T10:00:00Z");

    private JwtTokenProvider provider(String secret, String issuer, Instant now) {
        return new JwtTokenProvider(new JwtProperties(secret, Duration.ofHours(1), issuer), Clock.fixed(now, ZoneOffset.UTC));
    }

    @Test
    void tokenCarriesUsernameAndRole() {
        JwtTokenProvider p = provider(SECRET, "aisafe-auth", NOW);
        JwtTokenProvider.IssuedToken issued = p.generate("atcc", "ATCC");

        assertThat(issued.expiresAt()).isEqualTo(NOW.plus(Duration.ofHours(1)));
        assertThat(p.parse(issued.token())).contains(new JwtTokenProvider.TokenClaims("atcc", "ATCC"));
    }

    @Test
    void expiredTokenIsRejected() {
        String token = provider(SECRET, "aisafe-auth", NOW).generate("atcc", "ATCC").token();
        JwtTokenProvider later = provider(SECRET, "aisafe-auth", NOW.plus(Duration.ofHours(2)));
        assertThat(later.parse(token)).isEmpty();
    }

    @Test
    void tokenSignedWithAnotherSecretIsRejected() {
        String token = provider("another-secret-with-at-least-32-bytes-abcdefgh", "aisafe-auth", NOW).generate("atcc", "ATCC").token();
        assertThat(provider(SECRET, "aisafe-auth", NOW).parse(token)).isEmpty();
    }

    @Test
    void tokenFromAnotherIssuerIsRejected() {
        String token = provider(SECRET, "someone-else", NOW).generate("atcc", "ATCC").token();
        assertThat(provider(SECRET, "aisafe-auth", NOW).parse(token)).isEmpty();
    }

    @Test
    void garbageIsRejected() {
        assertThat(provider(SECRET, "aisafe-auth", NOW).parse("not-a-jwt")).isEmpty();
    }

    @Test
    void shortSecretIsRefused() {
        assertThatThrownBy(() -> new JwtProperties("short", Duration.ofHours(1), "aisafe-auth"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
