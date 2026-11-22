package pt.isep.sidis.aisafe.auth.application;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.auth.domain.*;

import java.time.Clock;
import java.util.List;

/**
 * Casos de uso de gestão de utilizadores (só ADMIN).
 * Cada escrita é guardada localmente e depois publicada para as outras instâncias (assíncrono, AP + LWW).
 */
@Service
public class UserManagementService {

    private final SystemUserRepository repository;
    private final PasswordEncoder passwordEncoder;
    private final UserEventPublisher events;
    private final Clock clock;
    private final String replicaId;

    public UserManagementService(SystemUserRepository repository, PasswordEncoder passwordEncoder,
                                 UserEventPublisher events, Clock clock,
                                 @Value("${aisafe.instance.id}") String instanceId) {
        this.repository = repository;
        this.passwordEncoder = passwordEncoder;
        this.events = events;
        this.clock = clock;
        this.replicaId = instanceId;
    }

    @Transactional
    public SystemUser create(String rawUsername, String rawPassword, Role role) {
        Username username = new Username(rawUsername);
        if (repository.existsById(username)) {
            throw new UserAlreadyExistsException(username);
        }
        SystemUser user = SystemUser.create(username, passwordEncoder.encode(rawPassword), role, clock.instant(), replicaId);
        SystemUser saved = repository.saveAndFlush(user);
        events.userChanged(saved);
        return saved;
    }

    @Transactional(readOnly = true)
    public List<SystemUser> list() {
        return repository.findAll();
    }

    @Transactional(readOnly = true)
    public SystemUser get(String rawUsername) {
        Username username = new Username(rawUsername);
        return repository.findById(username).orElseThrow(() -> new UserNotFoundException(username));
    }

    @Transactional
    public SystemUser changeStatus(String rawUsername, boolean enabled) {
        SystemUser user = get(rawUsername);
        user.changeStatus(enabled, clock.instant(), replicaId);
        SystemUser saved = repository.saveAndFlush(user);
        events.userChanged(saved);
        return saved;
    }
}
