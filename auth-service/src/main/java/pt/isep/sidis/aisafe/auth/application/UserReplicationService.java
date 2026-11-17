package pt.isep.sidis.aisafe.auth.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.auth.domain.SystemUser;
import pt.isep.sidis.aisafe.auth.domain.SystemUserRepository;
import pt.isep.sidis.aisafe.auth.infrastructure.peers.PeerClient;
import pt.isep.sidis.aisafe.auth.infrastructure.peers.ReplicaProperties;

import java.util.List;
import java.util.Optional;

/**
 * Replicação total dos utilizadores entre as réplicas do Auth (consistência eventual).
 *
 * 1. Propagação: depois de uma escrita local, envia o novo estado a cada par (best-effort, com retry).
 * 2. Aplicação: ao receber um estado de um par, aplica-o se for mais recente (last-writer-wins).
 * 3. Anti-entropia: no arranque e periodicamente, pede a lista completa aos pares e funde-a — assim uma
 *    réplica que esteve em baixo, ou que perdeu uma propagação, acaba por convergir.
 */
@Service
public class UserReplicationService {

    private static final Logger log = LoggerFactory.getLogger(UserReplicationService.class);
    private static final int MAX_ATTEMPTS = 3;
    private static final long INITIAL_BACKOFF_MS = 500;

    public enum ApplyResult { CREATED, UPDATED, IGNORED }

    private final SystemUserRepository repository;
    private final PeerClient peerClient;
    private final List<String> peers;

    public UserReplicationService(SystemUserRepository repository, PeerClient peerClient, ReplicaProperties properties) {
        this.repository = repository;
        this.peerClient = peerClient;
        this.peers = properties.peers();
    }

    /** Envia o estado a todos os pares, sem bloquear quem fez a escrita. */
    @Async
    public void propagate(SystemUser user) {
        ReplicatedUserState state = ReplicatedUserState.of(user);
        for (String peer : peers) {
            pushWithRetry(peer, state);
        }
    }

    // Retry com backoff exponencial (500 ms, 1 s). Se falhar, a anti-entropia trata do resto.
    private void pushWithRetry(String peer, ReplicatedUserState state) {
        long backoff = INITIAL_BACKOFF_MS;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                peerClient.pushUser(peer, state);
                log.info("Replicated user '{}' to {}", state.username(), peer);
                return;
            } catch (RuntimeException e) {
                log.warn("Attempt {}/{} to replicate user '{}' to {} failed: {}",
                        attempt, MAX_ATTEMPTS, state.username(), peer, e.getMessage());
                if (attempt < MAX_ATTEMPTS && !sleep(backoff)) return;
                backoff *= 2;
            }
        }
        log.warn("Giving up replicating user '{}' to {} (will converge via anti-entropy)", state.username(), peer);
    }

    /** Aplica um estado vindo de um par, segundo last-writer-wins. */
    @Transactional
    public ApplyResult apply(ReplicatedUserState state) {
        SystemUser incoming = state.toDomain();
        Optional<SystemUser> local = repository.findById(incoming.getUsername());
        if (local.isEmpty()) {
            repository.save(incoming);
            return ApplyResult.CREATED;
        }
        SystemUser current = local.get();
        if (current.isOlderThan(incoming.getUpdatedAt(), incoming.getOriginReplica())) {
            current.overwriteWith(incoming);
            repository.save(current);
            return ApplyResult.UPDATED;
        }
        return ApplyResult.IGNORED;
    }

    @Transactional(readOnly = true)
    public List<ReplicatedUserState> snapshot() {
        return repository.findAll().stream().map(ReplicatedUserState::of).toList();
    }

    @EventListener(ApplicationReadyEvent.class)
    public void syncOnStartup() {
        syncFromPeers();
    }

    @Scheduled(initialDelayString = "${aisafe.replica.sync-interval:60s}", fixedDelayString = "${aisafe.replica.sync-interval:60s}")
    public void periodicSync() {
        syncFromPeers();
    }

    /** Anti-entropia: funde o estado de cada par disponível. Um par em baixo é apenas ignorado. */
    public void syncFromPeers() {
        for (String peer : peers) {
            try {
                List<ReplicatedUserState> remote = peerClient.fetchAllUsers(peer);
                long changed = remote.stream().map(this::apply).filter(r -> r != ApplyResult.IGNORED).count();
                if (changed > 0) {
                    log.info("Anti-entropy with {}: {} user(s) created/updated", peer, changed);
                }
            } catch (RuntimeException e) {
                log.warn("Anti-entropy with {} skipped (peer unavailable): {}", peer, e.getMessage());
            }
        }
    }

    private static boolean sleep(long millis) {
        try {
            Thread.sleep(millis);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
