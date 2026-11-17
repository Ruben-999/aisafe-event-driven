package pt.isep.sidis.aisafe.maintenance.command.reference;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/** Cópia local dos modelos (lado de escrita). */
public interface ModelRefRepository extends JpaRepository<ModelRef, String> {

    Optional<ModelRef> findByModelNameIgnoreCase(String modelName);
}
