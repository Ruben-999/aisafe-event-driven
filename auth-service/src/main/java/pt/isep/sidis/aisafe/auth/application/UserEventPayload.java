package pt.isep.sidis.aisafe.auth.application;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import pt.isep.sidis.aisafe.auth.domain.Role;
import pt.isep.sidis.aisafe.auth.domain.SystemUser;
import pt.isep.sidis.aisafe.auth.domain.Username;

import java.time.Instant;

/**
 * Payload do evento {@code auth.user.changed} (ver {@code docs/Eventos.md} e {@code contracts/examples/auth.user.changed.json}).
 * Leva o estado completo do utilizador (event-carried state transfer) para replicação total com last-writer-wins.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record UserEventPayload(
        String username,
        String passwordHash,
        String role,
        boolean enabled,
        Instant updatedAt,
        String originInstance) {

    public static final String EVENT_USER_CHANGED = "auth.user.changed";

    public static UserEventPayload of(SystemUser user) {
        return new UserEventPayload(
                user.getUsername().value(),
                user.getPasswordHash(),
                user.getRole().name(),
                user.isEnabled(),
                user.getUpdatedAt(),
                user.getOriginReplica());
    }

    public SystemUser toSystemUser() {
        return SystemUser.fromReplica(
                new Username(username),
                passwordHash,
                Role.valueOf(role),
                enabled,
                updatedAt,
                originInstance);
    }
}
