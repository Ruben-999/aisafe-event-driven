package pt.isep.sidis.aisafe.maintenance.domain;

import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.ArrayList;
import java.util.List;

/** Acesso aos registos guardados NESTA réplica (o shard local). As consultas globais juntam os shards dos pares. */
public interface MaintenanceRecordRepository extends JpaRepository<MaintenanceRecord, String>,
        JpaSpecificationExecutor<MaintenanceRecord> {

    default List<MaintenanceRecord> search(RecordSearchCriteria criteria) {
        return findAll(matching(criteria), Sort.by(Sort.Direction.DESC, "details.startDate").and(Sort.by("id")));
    }

    static Specification<MaintenanceRecord> matching(RecordSearchCriteria c) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (c.aircraft() != null) predicates.add(cb.equal(root.get("aircraftRegistration"), c.aircraft()));
            if (c.component() != null) predicates.add(cb.equal(root.get("component"), c.component()));
            if (c.status() != null) predicates.add(cb.equal(root.get("status"), c.status()));
            if (c.from() != null) predicates.add(cb.greaterThanOrEqualTo(root.get("details").get("startDate"), c.from()));
            if (c.to() != null) predicates.add(cb.lessThanOrEqualTo(root.get("details").get("startDate"), c.to()));
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }
}
