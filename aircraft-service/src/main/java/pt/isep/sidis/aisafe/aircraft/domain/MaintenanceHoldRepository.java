package pt.isep.sidis.aisafe.aircraft.domain;

import org.springframework.data.jpa.repository.JpaRepository;

public interface MaintenanceHoldRepository extends JpaRepository<MaintenanceHold, String> {

    long countByRegistration(String registration);
}
