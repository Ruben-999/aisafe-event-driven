package pt.isep.sidis.aisafe.auth.domain;

import org.springframework.data.jpa.repository.JpaRepository;

/** A interface do repositório pertence ao domínio (DDD); a implementação é gerada pelo Spring Data JPA. */
public interface SystemUserRepository extends JpaRepository<SystemUser, Username> {
}
