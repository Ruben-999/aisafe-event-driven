package pt.isep.sidis.aisafe.maintenance.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.maintenance.domain.MaintenanceTemplate;
import pt.isep.sidis.aisafe.maintenance.domain.MaintenanceTemplateRepository;
import pt.isep.sidis.aisafe.maintenance.infrastructure.peers.PeerClient;
import pt.isep.sidis.aisafe.maintenance.infrastructure.peers.ReplicaProperties;

import java.util.List;
import java.util.Optional;

/**
 * Replicação total dos templates entre as réplicas do Maintenance (consistência eventual) — o mesmo mecanismo do Auth
 * (utilizadores) e do Aircraft (modelos):
 * <ol>
 *   <li><b>Propagação</b> assíncrona do novo estado a cada par, com retry e backoff exponencial;</li>
 *   <li><b>Aplicação</b> por last-writer-wins ({@code updatedAt} + {@code originReplica});</li>
 *   <li><b>Anti-entropia</b> no arranque e periódica: uma réplica que esteve em baixo acaba por convergir.</li>
 * </ol>
 */
@Service
public class TemplateReplicationService {

    private static final Logger log = LoggerFactory.getLogger(TemplateReplicationService.class);
    private static final int MAX_ATTEMPTS = 3;
    private static final long INITIAL_BACKOFF_MS = 500;

    public enum ApplyResult { CREATED, UPDATED, IGNORED }

    private final MaintenanceTemplateRepository repository;
    private final PeerClient peerClient;
    private final List<String> peers;

    public TemplateReplicationService(MaintenanceTemplateRepository repository, PeerClient peerClient,
                                      ReplicaProperties properties) {
        this.repository = repository;
        this.peerClient = peerClient;
        this.peers = properties.peers();
    }

    @Async
    public void propagate(TemplateState state) {
        for (String peer : peers) {
            long backoff = INITIAL_BACKOFF_MS;
            for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
                try {
                    peerClient.pushTemplate(peer, state);
                    log.info("Replicated maintenance template '{}' to {}", state.name(), peer);
                    break;
                } catch (RuntimeException e) {
                    log.warn("Attempt {}/{} to replicate template '{}' to {} failed: {}",
                            attempt, MAX_ATTEMPTS, state.name(), peer, e.getMessage());
                    if (attempt == MAX_ATTEMPTS) {
                        log.warn("Giving up replicating template '{}' to {} (will converge via anti-entropy)", state.name(), peer);
                    } else if (!sleep(backoff)) {
                        return;
                    }
                    backoff *= 2;
                }
            }
        }
    }

    /** Aplica um estado vindo de um par, segundo last-writer-wins. */
    @Transactional
    public ApplyResult apply(TemplateState state) {
        MaintenanceTemplate incoming = state.toDomain();
        Optional<MaintenanceTemplate> local = repository.findById(incoming.getId());
        if (local.isEmpty()) {
            repository.save(incoming);
            return ApplyResult.CREATED;
        }
        MaintenanceTemplate current = local.get();
        if (current.isOlderThan(incoming.getUpdatedAt(), incoming.getOriginReplica())) {
            current.overwriteWith(incoming);
            repository.save(current);
            return ApplyResult.UPDATED;
        }
        return ApplyResult.IGNORED;
    }

    @Transactional(readOnly = true)
    public List<TemplateState> snapshot() {
        return repository.findAllByOrderByNameAsc().stream().map(TemplateState::of).toList();
    }

    @EventListener(ApplicationReadyEvent.class)
    public void syncOnStartup() {
        syncFromPeers();
    }

    @Scheduled(initialDelayString = "${aisafe.replica.sync-interval:60s}", fixedDelayString = "${aisafe.replica.sync-interval:60s}")
    public void periodicSync() {
        syncFromPeers();
    }

    /** Anti-entropia: funde os templates de cada par disponível. Um par em baixo é apenas ignorado. */
    public void syncFromPeers() {
        for (String peer : peers) {
            try {
                long changed = peerClient.fetchTemplates(peer).stream().map(this::apply)
                        .filter(r -> r != ApplyResult.IGNORED).count();
                if (changed > 0) {
                    log.info("Anti-entropy with {}: {} maintenance template(s) created/updated", peer, changed);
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
