package pt.isep.sidis.aisafe.auth.bootstrap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import pt.isep.sidis.aisafe.auth.domain.Role;
import pt.isep.sidis.aisafe.auth.domain.SystemUser;
import pt.isep.sidis.aisafe.auth.domain.SystemUserRepository;
import pt.isep.sidis.aisafe.auth.domain.Username;

import java.time.Instant;
import java.util.List;

/**
 * Cria os utilizadores iniciais (os mesmos do monólito PSOFT) se ainda não existirem.
 * Todas as réplicas criam exatamente o mesmo estado: mesmo username, updatedAt = EPOCH e origem "bootstrap".
 * Com updatedAt = EPOCH, qualquer alteração real posterior ganha sempre na regra last-writer-wins.
 */
@Component
public class UserBootstrapper implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(UserBootstrapper.class);
    private static final String ORIGIN = "bootstrap";

    private record Seed(String username, String password, Role role) {}

    private static final List<Seed> SEEDS = List.of(
            new Seed("admin", "admin123", Role.ADMIN),
            new Seed("atcc", "atcc123", Role.ATCC),
            new Seed("backoffice", "bo123", Role.BACKOFFICE_OPERATOR),
            new Seed("supervisor", "sup123", Role.MAINTENANCE_SUPERVISOR),
            new Seed("technician", "tech123", Role.MAINTENANCE_TECHNICIAN));

    private final SystemUserRepository repository;
    private final PasswordEncoder passwordEncoder;

    public UserBootstrapper(SystemUserRepository repository, PasswordEncoder passwordEncoder) {
        this.repository = repository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    public void run(String... args) {
        for (Seed seed : SEEDS) {
            Username username = new Username(seed.username());
            if (!repository.existsById(username)) {
                repository.save(SystemUser.fromReplica(username, passwordEncoder.encode(seed.password()),
                        seed.role(), true, Instant.EPOCH, ORIGIN));
                log.info("Bootstrap user '{}' created", seed.username());
            }
        }
    }
}
