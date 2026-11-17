package pt.isep.sidis.aisafe.auth.application;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import pt.isep.sidis.aisafe.auth.domain.Role;
import pt.isep.sidis.aisafe.auth.domain.SystemUser;
import pt.isep.sidis.aisafe.auth.domain.SystemUserRepository;
import pt.isep.sidis.aisafe.auth.domain.Username;
import pt.isep.sidis.aisafe.auth.infrastructure.security.JwtProperties;
import pt.isep.sidis.aisafe.auth.infrastructure.security.JwtTokenProvider;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LoginServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-28T10:00:00Z");

    private final PasswordEncoder encoder = new BCryptPasswordEncoder(4); // custo baixo para testes rápidos
    private final SystemUserRepository repository = mock(SystemUserRepository.class);
    private JwtTokenProvider tokenProvider;
    private LoginService service;

    @BeforeEach
    void setUp() {
        tokenProvider = new JwtTokenProvider(
                new JwtProperties("test-jwt-secret-with-at-least-32-bytes-0123456789", Duration.ofHours(1), "aisafe-auth"),
                Clock.fixed(NOW, ZoneOffset.UTC));
        service = new LoginService(repository, encoder, tokenProvider);
        when(repository.findById(any())).thenReturn(Optional.empty());
    }

    private void givenUser(String username, String password, boolean enabled) {
        SystemUser user = SystemUser.fromReplica(new Username(username), encoder.encode(password), Role.ATCC, enabled, NOW, "auth-r1");
        when(repository.findById(new Username(username))).thenReturn(Optional.of(user));
    }

    @Test
    void validCredentialsReturnTokenWithRole() {
        givenUser("atcc", "atcc123", true);

        LoginService.LoginResult result = service.login("atcc", "atcc123");

        assertThat(result.username()).isEqualTo("atcc");
        assertThat(result.role()).isEqualTo("ATCC");
        assertThat(tokenProvider.parse(result.token())).contains(new JwtTokenProvider.TokenClaims("atcc", "ATCC"));
    }

    @Test
    void wrongPasswordIsRejected() {
        givenUser("atcc", "atcc123", true);
        assertThatThrownBy(() -> service.login("atcc", "wrong")).isInstanceOf(InvalidCredentialsException.class);
    }

    @Test
    void unknownUserIsRejected() {
        assertThatThrownBy(() -> service.login("ghost", "x")).isInstanceOf(InvalidCredentialsException.class);
    }

    @Test
    void disabledUserIsRejected() {
        givenUser("atcc", "atcc123", false);
        assertThatThrownBy(() -> service.login("atcc", "atcc123")).isInstanceOf(InvalidCredentialsException.class);
    }

    @Test
    void malformedUsernameIsTreatedAsInvalidCredentials() {
        assertThatThrownBy(() -> service.login("a b", "x")).isInstanceOf(InvalidCredentialsException.class);
    }
}
