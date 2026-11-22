package pt.isep.sidis.aisafe.auth.domain;

import jakarta.persistence.*;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Aggregate Root — utilizador do sistema.
 *
 * Os utilizadores são replicados integralmente por todas as réplicas do Auth. Cada alteração fica
 * marcada com o instante ({@code updatedAt}) e a réplica de origem ({@code originReplica}); estes dois
 * campos decidem conflitos entre réplicas segundo a regra last-writer-wins (ver docs/Decisoes.md).
 */
@Entity
@Table(name = "system_users")
public class SystemUser {

    @EmbeddedId
    private Username username;

    @Column(nullable = false)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private Role role;

    @Column(nullable = false)
    private boolean enabled;

    @Column(nullable = false)
    private Instant updatedAt;

    @Column(nullable = false, length = 50)
    private String originReplica;

    // Optimistic locking para escritas concorrentes dentro da mesma réplica.
    @Version
    private Long version;

    protected SystemUser() {} // JPA

    private SystemUser(Username username, String passwordHash, Role role, boolean enabled,
                       Instant updatedAt, String originReplica) {
        if (username == null || passwordHash == null || passwordHash.isBlank() || role == null
                || updatedAt == null || originReplica == null || originReplica.isBlank()) {
            throw new IllegalArgumentException("SystemUser attributes cannot be null or blank.");
        }
        this.username = username;
        this.passwordHash = passwordHash;
        this.role = role;
        this.enabled = enabled;
        this.updatedAt = truncate(updatedAt);
        this.originReplica = originReplica;
    }

    /** Novo utilizador, criado nesta réplica. Nasce ativo. */
    public static SystemUser create(Username username, String passwordHash, Role role,
                                    Instant now, String replicaId) {
        return new SystemUser(username, passwordHash, role, true, now, replicaId);
    }

    /** Reconstrói o estado recebido de uma réplica par. */
    public static SystemUser fromReplica(Username username, String passwordHash, Role role, boolean enabled,
                                         Instant updatedAt, String originReplica) {
        return new SystemUser(username, passwordHash, role, enabled, updatedAt, originReplica);
    }

    public void changeStatus(boolean enabled, Instant now, String replicaId) {
        this.enabled = enabled;
        touch(now, replicaId);
    }

    /**
     * Last-writer-wins: o estado recebido só substitui o local se for mais recente.
     * Em empate de instante, desempata pelo identificador da réplica (ordem lexicográfica),
     * para que todas as réplicas cheguem à mesma decisão.
     */
    public boolean isOlderThan(Instant otherUpdatedAt, String otherOriginReplica) {
        Instant other = truncate(otherUpdatedAt);
        int cmp = this.updatedAt.compareTo(other);
        return cmp < 0 || (cmp == 0 && this.originReplica.compareTo(otherOriginReplica) < 0);
    }

    /** Substitui o estado local pelo de uma réplica par (depois de {@link #isOlderThan} confirmar). */
    public void overwriteWith(SystemUser newer) {
        if (!this.username.equals(newer.username)) {
            throw new IllegalArgumentException("Cannot overwrite a user with a different username.");
        }
        this.passwordHash = newer.passwordHash;
        this.role = newer.role;
        this.enabled = newer.enabled;
        this.updatedAt = newer.updatedAt;
        this.originReplica = newer.originReplica;
    }

    private void touch(Instant now, String replicaId) {
        this.updatedAt = truncate(now);
        this.originReplica = replicaId;
    }

    // O PostgreSQL guarda microssegundos: truncar evita que o mesmo estado pareça diferente após ser lido da BD.
    private static Instant truncate(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS);
    }

    public Username getUsername() { return username; }
    public String getPasswordHash() { return passwordHash; }
    public Role getRole() { return role; }
    public boolean isEnabled() { return enabled; }
    public Instant getUpdatedAt() { return updatedAt; }
    public String getOriginReplica() { return originReplica; }
    public Long getVersion() { return version; }
}
