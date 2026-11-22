package pt.isep.sidis.aisafe.auth.application;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import pt.isep.sidis.aisafe.auth.domain.Role;
import pt.isep.sidis.aisafe.auth.domain.SystemUser;
import pt.isep.sidis.aisafe.auth.domain.SystemUserRepository;
import pt.isep.sidis.aisafe.auth.domain.Username;
import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.outbox.Inbox;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class UserReplicaEventHandlerTest {

    private static final Instant T1 = Instant.parse("2026-11-22T10:00:00Z");
    private static final Instant T2 = Instant.parse("2026-11-22T10:05:00Z");

    private final SystemUserRepository repository = mock(SystemUserRepository.class);
    private final Inbox inbox = mock(Inbox.class);
    private final ObjectMapper json = new ObjectMapper();
    private UserReplicaEventHandler handler;

    @BeforeEach
    void setUp() {
        PlatformTransactionManager txManager = new PlatformTransactionManager() {
            @Override public TransactionStatus getTransaction(TransactionDefinition definition) { return new SimpleTransactionStatus(); }
            @Override public void commit(TransactionStatus status) {}
            @Override public void rollback(TransactionStatus status) {}
        };
        when(inbox.runOnce(any(), eq(UserReplicaEventHandler.INBOX_CONSUMER), any())).thenAnswer(inv -> {
            inv.getArgument(2, Runnable.class).run();
            return true;
        });
        handler = new UserReplicaEventHandler(repository, inbox, txManager, json, "auth-r1");
    }

    private EventEnvelope envelope(String username, boolean enabled, Instant updatedAt, String origin) {
        return new EventEnvelope(UUID.randomUUID().toString(), UserEventPayload.EVENT_USER_CHANGED, 1, username, 1,
                updatedAt, origin, UUID.randomUUID().toString(), null,
                json.valueToTree(new UserEventPayload(username, "$2a$10$hash", "ATCC", enabled, updatedAt, origin)));
    }

    @Test
    void subscribesToAuthUserChanged() {
        assertThat(handler.routingPatterns()).containsExactly("auth.user.changed");
    }

    @Test
    void insertsWhenUserDoesNotExistLocally() {
        when(repository.findById(new Username("alice"))).thenReturn(Optional.empty());

        handler.handle(envelope("alice", true, T1, "auth-r2"));

        verify(repository).save(argThat(u -> u.getUsername().value().equals("alice")
                && u.getOriginReplica().equals("auth-r2") && u.isEnabled()));
    }

    @Test
    void overwritesWhenIncomingIsNewer() {
        SystemUser local = SystemUser.fromReplica(new Username("alice"), "$2a$10$old", Role.ATCC, true, T1, "auth-r1");
        when(repository.findById(new Username("alice"))).thenReturn(Optional.of(local));

        handler.handle(envelope("alice", false, T2, "auth-r2"));

        assertThat(local.isEnabled()).isFalse();
        assertThat(local.getOriginReplica()).isEqualTo("auth-r2");
        assertThat(local.getUpdatedAt()).isEqualTo(T2);
        verify(repository).save(local);
    }

    @Test
    void breaksTimestampTieByOriginInstanceLexicographically() {
        SystemUser local = SystemUser.fromReplica(new Username("alice"), "$2a$10$old", Role.ATCC, true, T1, "auth-r1");
        when(repository.findById(new Username("alice"))).thenReturn(Optional.of(local));

        // Mesmo instante T1, mas "auth-r2" > "auth-r1" → ganha "auth-r2"
        handler.handle(envelope("alice", false, T1, "auth-r2"));

        assertThat(local.isEnabled()).isFalse();
        assertThat(local.getOriginReplica()).isEqualTo("auth-r2");
        verify(repository).save(local);
    }

    @Test
    void ignoresStaleUpdate() {
        SystemUser local = SystemUser.fromReplica(new Username("alice"), "$2a$10$cur", Role.ATCC, false, T2, "auth-r2");
        when(repository.findById(new Username("alice"))).thenReturn(Optional.of(local));

        handler.handle(envelope("alice", true, T1, "auth-r1"));

        assertThat(local.isEnabled()).isFalse();
        verify(repository, never()).save(any());
    }
}
