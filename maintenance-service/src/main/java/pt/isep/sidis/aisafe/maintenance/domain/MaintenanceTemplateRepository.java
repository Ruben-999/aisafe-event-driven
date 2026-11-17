package pt.isep.sidis.aisafe.maintenance.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** Templates desta réplica — como estão replicados, cada réplica tem todos. */
public interface MaintenanceTemplateRepository extends JpaRepository<MaintenanceTemplate, String> {

    List<MaintenanceTemplate> findAllByOrderByNameAsc();
}
