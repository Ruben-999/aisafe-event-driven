package pt.isep.sidis.aisafe.auth.application;

import pt.isep.sidis.aisafe.auth.domain.Role;
import pt.isep.sidis.aisafe.auth.domain.SystemUser;
import pt.isep.sidis.aisafe.auth.domain.Username;

import java.time.Instant;

/**
 * Estado de um utilizador tal como é trocado entre réplicas do Auth.
 * Leva apenas o hash BCrypt da password — a password em claro nunca sai da réplica que a recebeu.
 */
public record ReplicatedUserState(String username, String passwordHash, Role role, boolean enabled,
                                  Instant updatedAt, String originReplica) {

    public static ReplicatedUserState of(SystemUser user) {
        return new ReplicatedUserState(user.getUsername().value(), user.getPasswordHash(), user.getRole(),
                user.isEnabled(), user.getUpdatedAt(), user.getOriginReplica());
    }

    public SystemUser toDomain() {
        return SystemUser.fromReplica(new Username(username), passwordHash, role, enabled, updatedAt, originReplica);
    }
}
