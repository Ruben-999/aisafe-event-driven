package pt.isep.sidis.aisafe.routes.domain;

import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Acesso às rotas guardadas NESTA réplica (o shard local). As pesquisas globais juntam os shards dos pares. */
public interface FlightRouteRepository extends JpaRepository<FlightRoute, String>, JpaSpecificationExecutor<FlightRoute> {

    Optional<FlightRoute> findByOriginIataAndDestinationIata(String originIata, String destinationIata);

    default List<FlightRoute> search(RouteSearchCriteria criteria) {
        return findAll(matching(criteria), Sort.by("originIata", "destinationIata"));
    }

    static Specification<FlightRoute> matching(RouteSearchCriteria c) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (c.origin() != null) predicates.add(cb.equal(root.get("originIata"), c.origin()));
            if (c.destination() != null) predicates.add(cb.equal(root.get("destinationIata"), c.destination()));
            if (c.airport() != null) {
                predicates.add(cb.or(cb.equal(root.get("originIata"), c.airport()),
                        cb.equal(root.get("destinationIata"), c.airport())));
            }
            if (c.activeOnly()) predicates.add(cb.equal(root.get("status"), RouteStatus.ACTIVE));
            if (c.maxRangeKm() != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("requirements").get("minRangeKm"), c.maxRangeKm()));
            }
            if (c.maxCapacity() != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("requirements").get("minCapacity"), c.maxCapacity()));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }
}
