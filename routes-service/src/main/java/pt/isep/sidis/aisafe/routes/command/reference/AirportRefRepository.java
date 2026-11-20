package pt.isep.sidis.aisafe.routes.command.reference;

import org.springframework.data.jpa.repository.JpaRepository;

/** Cópias locais dos aeroportos (lado de escrita). */
public interface AirportRefRepository extends JpaRepository<AirportRef, String> {
}
