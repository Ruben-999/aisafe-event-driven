package pt.isep.sidis.aisafe.auth.application;

import pt.isep.sidis.aisafe.auth.domain.SystemUser;

/**
 * Port: publica a alteração de um utilizador para as outras instâncias do Auth (replicação total, LWW).
 * No A1 era propagação REST + anti-entropia; no A2 passa a eventos {@code auth.user.*} no RabbitMQ.
 */
public interface UserEventPublisher {
    void userChanged(SystemUser user);
}
