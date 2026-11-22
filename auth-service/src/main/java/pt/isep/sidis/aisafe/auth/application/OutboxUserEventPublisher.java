package pt.isep.sidis.aisafe.auth.application;

import org.springframework.stereotype.Component;
import pt.isep.sidis.aisafe.auth.domain.SystemUser;
import pt.isep.sidis.aisafe.messaging.events.EventPublisher;

/**
 * Publica {@code auth.user.changed} através da Transactional Outbox ({@code aisafe-messaging}), na mesma transação
 * em que o utilizador é gravado no PostgreSQL local (Desenho §6.3, §6.7).
 */
@Component
public class OutboxUserEventPublisher implements UserEventPublisher {

    private final EventPublisher events;

    public OutboxUserEventPublisher(EventPublisher events) {
        this.events = events;
    }

    @Override
    public void userChanged(SystemUser user) {
        long version = user.getVersion() == null ? 0L : user.getVersion();
        events.publish(UserEventPayload.EVENT_USER_CHANGED, user.getUsername().value(), version,
                UserEventPayload.of(user));
    }
}
