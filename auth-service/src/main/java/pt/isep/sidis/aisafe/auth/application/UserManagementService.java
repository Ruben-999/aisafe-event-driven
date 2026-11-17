package pt.isep.sidis.aisafe.auth.application;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.auth.domain.*;
import pt.isep.sidis.aisafe.auth.infrastructure.peers.ReplicaProperties;

import java.time.Clock;
import java.util.List;

/**
 * Casos de uso de gestão de utilizadores (só ADMIN).
 * Cada escrita é guardada localmente e depois propagada às réplicas pares, de forma assíncrona:
 * o cliente recebe a resposta sem esperar pelos pares (disponibilidade > consistência imediata — AP).
 */
@Service
public class UserManagementService {

    private final SystemUserRepository repository;
    private final PasswordEncoder passwordEncoder;
    private final UserReplicationService replicationService;
    private final Clock clock;
    private final String replicaId;

    public UserManagementService(SystemUserRepository repository, PasswordEncoder passwordEncoder,
                                 UserReplicationService replicationService, Clock clock,
                                 ReplicaProperties replicaProperties) {
        this.repository = repository;
        this.passwordEncoder = passwordEncoder;
        this.replicationService = replicationService;
        this.clock = clock;
        this.replicaId = replicaProperties.id();
    }

    public SystemUser create(String rawUsername, String rawPassword, Role role) {
        Username username = new Username(rawUsername);
        if (repository.existsById(username)) {
            throw new UserAlreadyExistsException(username);
        }
        SystemUser user = SystemUser.create(username, passwordEncoder.encode(rawPassword), role, clock.instant(), replicaId);
        SystemUser saved = repository.save(user);
        replicationService.propagate(saved);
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

    public SystemUser changeStatus(String rawUsername, boolean enabled) {
        SystemUser user = get(rawUsername);
        user.changeStatus(enabled, clock.instant(), replicaId);
        SystemUser saved = repository.save(user);
        replicationService.propagate(saved);
        return saved;
    }
}
