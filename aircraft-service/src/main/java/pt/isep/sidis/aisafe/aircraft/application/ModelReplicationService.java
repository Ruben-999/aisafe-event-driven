package pt.isep.sidis.aisafe.aircraft.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftModel;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftModelRepository;
import pt.isep.sidis.aisafe.aircraft.infrastructure.peers.PeerClient;
import pt.isep.sidis.aisafe.aircraft.infrastructure.peers.ReplicaProperties;

import java.util.List;
import java.util.Optional;

/**
 * Replicação total dos modelos de aeronave entre as réplicas do Aircraft (consistência eventual):
 * <ol>
 *   <li><b>Propagação</b> — depois de uma escrita local, envia o novo estado a cada par (assíncrono, com retry
 *       e backoff exponencial), sem atrasar a resposta ao cliente.</li>
 *   <li><b>Aplicação</b> — um estado recebido só substitui o local se for mais recente (last-writer-wins).</li>
 *   <li><b>Anti-entropia</b> — no arranque e periodicamente, funde a lista completa de cada par: uma réplica que
 *       esteve em baixo, ou que perdeu uma propagação, acaba por convergir.</li>
 * </ol>
 * É o mesmo mecanismo do componente Auth (auth-service/docs/Decisoes.md, D5), aplicado aos modelos.
 */
@Service
public class ModelReplicationService {

    private static final Logger log = LoggerFactory.getLogger(ModelReplicationService.class);
    private static final int MAX_ATTEMPTS = 3;
    private static final long INITIAL_BACKOFF_MS = 500;

    public enum ApplyResult { CREATED, UPDATED, IGNORED }

    private final AircraftModelRepository repository;
    private final PeerClient peerClient;
    private final List<String> peers;

    public ModelReplicationService(AircraftModelRepository repository, PeerClient peerClient, ReplicaProperties properties) {
        this.repository = repository;
        this.peerClient = peerClient;
        this.peers = properties.peers();
    }

    @Async
    public void propagate(AircraftModelState state) {
        for (String peer : peers) {
            pushWithRetry(peer, state);
        }
    }

    private void pushWithRetry(String peer, AircraftModelState state) {
        long backoff = INITIAL_BACKOFF_MS;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                peerClient.pushModel(peer, state);
                log.info("Replicated aircraft model '{}' (rev {}) to {}", state.modelName(), state.revision(), peer);
                return;
            } catch (RuntimeException e) {
                log.warn("Attempt {}/{} to replicate model '{}' to {} failed: {}",
                        attempt, MAX_ATTEMPTS, state.modelName(), peer, e.getMessage());
                if (attempt < MAX_ATTEMPTS && !sleep(backoff)) return;
                backoff *= 2;
            }
        }
        log.warn("Giving up replicating model '{}' to {} (will converge via anti-entropy)", state.modelName(), peer);
    }

    /** Aplica um estado vindo de um par, segundo last-writer-wins. */
    @Transactional
    public ApplyResult apply(AircraftModelState state) {
        AircraftModel incoming = state.toDomain();
        Optional<AircraftModel> local = repository.findById(incoming.getModelName());
        if (local.isEmpty()) {
            repository.save(incoming);
            return ApplyResult.CREATED;
        }
        AircraftModel current = local.get();
        if (current.isOlderThan(incoming.getUpdatedAt(), incoming.getOriginReplica())) {
            current.overwriteWith(incoming);
            repository.save(current);
            return ApplyResult.UPDATED;
        }
        return ApplyResult.IGNORED;
    }

    @Transactional(readOnly = true)
    public List<AircraftModelState> snapshot() {
        return repository.findAllByOrderByModelNameAsc().stream().map(AircraftModelState::of).toList();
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
                long changed = peerClient.fetchModels(peer).stream().map(this::apply)
                        .filter(r -> r != ApplyResult.IGNORED).count();
                if (changed > 0) {
                    log.info("Anti-entropy with {}: {} aircraft model(s) created/updated", peer, changed);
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
