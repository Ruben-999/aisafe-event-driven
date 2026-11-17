package pt.isep.sidis.aisafe.airports.domain;

import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.ArrayList;
import java.util.List;

/** Acesso aos aeroportos guardados NESTA réplica (o shard local). */
public interface AirportRepository extends JpaRepository<Airport, IataCode>, JpaSpecificationExecutor<Airport> {

    /** US108 — pesquisa local por nome, cidade e/ou país (contém, sem diferenciar maiúsculas). */
    default List<Airport> search(AirportSearchCriteria criteria) {
        return findAll(matching(criteria), Sort.by("iataCode.code"));
    }

    static Specification<Airport> matching(AirportSearchCriteria c) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (c.name() != null) {
                predicates.add(cb.like(cb.lower(root.get("details").get("name")), "%" + c.name().toLowerCase() + "%"));
            }
            if (c.city() != null) {
                predicates.add(cb.like(cb.lower(root.get("details").get("city")), "%" + c.city().toLowerCase() + "%"));
            }
            if (c.country() != null) {
                predicates.add(cb.like(cb.lower(root.get("details").get("country")), "%" + c.country().toLowerCase() + "%"));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }
}
