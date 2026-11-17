package pt.isep.sidis.aisafe.aircraft.domain;

import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** Acesso às aeronaves guardadas NESTA réplica (o shard local). */
public interface AircraftRepository extends JpaRepository<Aircraft, RegistrationNumber>, JpaSpecificationExecutor<Aircraft> {

    /**
     * US104 — pesquisa local por modelo, estado e/ou ano de fabrico (null = sem filtro).
     * O resultado completo junta este shard com os dos pares (AircraftQueryService).
     */
    default List<Aircraft> search(AircraftSearchCriteria criteria) {
        return findAll(matching(criteria), Sort.by("registrationNumber.number"));
    }

    static Specification<Aircraft> matching(AircraftSearchCriteria c) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (c.modelName() != null) {
                predicates.add(cb.equal(cb.lower(root.get("model").get("modelName")), c.modelName().toLowerCase()));
            }
            if (c.status() != null) {
                predicates.add(cb.equal(root.get("status"), c.status()));
            }
            if (c.year() != null) {
                predicates.add(cb.between(root.get("manufacturingDate").get("date"),
                        LocalDate.of(c.year(), 1, 1), LocalDate.of(c.year(), 12, 31)));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }
}
