package pt.isep.sidis.aisafe.auth.application;

import org.springframework.stereotype.Component;
import pt.isep.sidis.aisafe.auth.domain.SystemUser;

// TODO(A2): publicar auth.user.changed via outbox (aisafe-messaging) — ver docs/Eventos.md e Desenho §6.7.
@Component
class NoOpUserEventPublisher implements UserEventPublisher {
    @Override
    public void userChanged(SystemUser user) {
        // temporário: cada instância do Auth fica só com os seus utilizadores
    }
}
