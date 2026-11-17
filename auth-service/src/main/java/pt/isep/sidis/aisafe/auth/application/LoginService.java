package pt.isep.sidis.aisafe.auth.application;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.auth.domain.SystemUser;
import pt.isep.sidis.aisafe.auth.domain.SystemUserRepository;
import pt.isep.sidis.aisafe.auth.domain.Username;
import pt.isep.sidis.aisafe.auth.infrastructure.security.JwtTokenProvider;

import java.time.Instant;

/** Autentica um utilizador e emite o JWT. Funciona em qualquer réplica, porque todas têm todos os utilizadores. */
@Service
public class LoginService {

    private final SystemUserRepository repository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider tokenProvider;

    public LoginService(SystemUserRepository repository, PasswordEncoder passwordEncoder, JwtTokenProvider tokenProvider) {
        this.repository = repository;
        this.passwordEncoder = passwordEncoder;
        this.tokenProvider = tokenProvider;
    }

    @Transactional(readOnly = true)
    public LoginResult login(String rawUsername, String rawPassword) {
        Username username;
        try {
            username = new Username(rawUsername);
        } catch (IllegalArgumentException e) {
            throw new InvalidCredentialsException(); // formato inválido = credenciais inválidas (401, não 400)
        }
        SystemUser user = repository.findById(username).orElseThrow(InvalidCredentialsException::new);
        if (!user.isEnabled() || rawPassword == null || !passwordEncoder.matches(rawPassword, user.getPasswordHash())) {
            throw new InvalidCredentialsException();
        }
        JwtTokenProvider.IssuedToken token = tokenProvider.generate(user.getUsername().value(), user.getRole().name());
        return new LoginResult(token.token(), user.getUsername().value(), user.getRole().name(), token.expiresAt());
    }

    public record LoginResult(String token, String username, String role, Instant expiresAt) {}
}
