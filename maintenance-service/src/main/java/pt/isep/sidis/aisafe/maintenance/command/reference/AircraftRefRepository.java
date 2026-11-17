package pt.isep.sidis.aisafe.maintenance.command.reference;

import org.springframework.data.jpa.repository.JpaRepository;

/** Cópia local das aeronaves (lado de escrita). */
public interface AircraftRefRepository extends JpaRepository<AircraftRef, String> {}
