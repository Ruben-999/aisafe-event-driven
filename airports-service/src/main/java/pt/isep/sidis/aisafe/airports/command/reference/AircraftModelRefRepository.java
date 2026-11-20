package pt.isep.sidis.aisafe.airports.command.reference;

import org.springframework.data.jpa.repository.JpaRepository;

/** Cópias locais dos modelos de aeronave (lado de escrita). */
public interface AircraftModelRefRepository extends JpaRepository<AircraftModelRef, String> {
}
