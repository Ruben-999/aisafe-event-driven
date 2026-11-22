package pt.isep.sidis.aisafe.auth.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import pt.isep.sidis.aisafe.auth.domain.SystemUser;
import pt.isep.sidis.aisafe.auth.domain.SystemUserRepository;
import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.events.EventHandler;
import pt.isep.sidis.aisafe.messaging.outbox.Inbox;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Optional;

/**
 * Consome eventos {@code auth.user.changed} e aplica-os à BD local com idempotência ({@link Inbox}) e resolução de
 * conflitos <i>last-writer-wins</i> ({@code updatedAt}, desempate por {@code originInstance}) — Desenho §6.7.
 *
 * <p>O evento não é ignorado apenas por {@code originInstance} coincidir com esta instância: se uma instância perder
 * a BD e receber um <i>replay</i> da outra, o estado volta a ser criado localmente; se já o tiver atualizado, a regra
 * LWW ignora-o sem reescrever.</p>
 */
@Component
public class UserReplicaEventHandler implements EventHandler {

    private static final Logger log = LoggerFactory.getLogger(UserReplicaEventHandler.class);
    static final String INBOX_CONSUMER = "auth-user-replica";

    private final SystemUserRepository repository;
    private final Inbox inbox;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    private final String instanceId;

    public UserReplicaEventHandler(SystemUserRepository repository, Inbox inbox,
                                   PlatformTransactionManager transactionManager, ObjectMapper json,
                                   @Value("${aisafe.instance.id}") String instanceId) {
        this.repository = repository;
        this.inbox = inbox;
        this.transactions = new TransactionTemplate(transactionManager);
        this.json = json;
        this.instanceId = instanceId;
    }

    @Override
    public List<String> routingPatterns() {
        return List.of(UserEventPayload.EVENT_USER_CHANGED);
    }

    @Override
    public void handle(EventEnvelope event) {
        transactions.executeWithoutResult(tx ->
                inbox.runOnce(event.eventId(), INBOX_CONSUMER, () -> apply(event)));
    }

    private void apply(EventEnvelope event) {
        UserEventPayload payload = json.treeToValue(event.payload(), UserEventPayload.class);
        SystemUser incoming = payload.toSystemUser();
        Optional<SystemUser> existingOpt = repository.findById(incoming.getUsername());
        if (existingOpt.isEmpty()) {
            repository.save(incoming);
            log.info("[{}] Replicated new user '{}' from {} (updatedAt={})",
                    instanceId, incoming.getUsername().value(), incoming.getOriginReplica(), incoming.getUpdatedAt());
            return;
        }
        SystemUser existing = existingOpt.get();
        if (existing.isOlderThan(incoming.getUpdatedAt(), incoming.getOriginReplica())) {
            existing.overwriteWith(incoming);
            repository.save(existing);
            log.info("[{}] Updated user '{}' via LWW from {} (enabled={}, updatedAt={})",
                    instanceId, incoming.getUsername().value(), incoming.getOriginReplica(),
                    incoming.isEnabled(), incoming.getUpdatedAt());
        } else {
            log.debug("[{}] Ignored stale/current user event for '{}' from {} (local={}, incoming={})",
                    instanceId, incoming.getUsername().value(), incoming.getOriginReplica(),
                    existing.getUpdatedAt(), incoming.getUpdatedAt());
        }
    }
}
