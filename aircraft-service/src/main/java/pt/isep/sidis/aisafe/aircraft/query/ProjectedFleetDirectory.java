package pt.isep.sidis.aisafe.aircraft.query;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;
import pt.isep.sidis.aisafe.aircraft.application.FleetDirectory;
import pt.isep.sidis.aisafe.aircraft.application.FlightStats;
import pt.isep.sidis.aisafe.aircraft.application.RouteSummary;
import pt.isep.sidis.aisafe.aircraft.query.ActivityDocuments.FlightActivity;
import pt.isep.sidis.aisafe.aircraft.query.ActivityDocuments.RouteDocument;
import pt.isep.sidis.aisafe.messaging.ConditionalOnQuerySide;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Port {@link FleetDirectory} sobre as projeções locais (substitui os GETs ao Routes e ao Flight Ops do A1):
 * rotas compatíveis (US203) e horas de operação por aeronave (US206, US204).
 */
@Component
@ConditionalOnQuerySide
public class ProjectedFleetDirectory implements FleetDirectory {

    private final MongoTemplate mongo;

    public ProjectedFleetDirectory(MongoTemplate mongo) {
        this.mongo = mongo;
    }

    @Override
    public List<RouteSummary> compatibleRoutes(double range, int capacity) {
        return mongo.find(Query.query(Criteria.where("status").is("ACTIVE")), RouteDocument.class).stream()
                .filter(r -> (r.minimumRangeKm() == null || r.minimumRangeKm() <= range)
                        && (r.minimumCapacity() == null || r.minimumCapacity() <= capacity))
                .sorted(Comparator.comparing(RouteDocument::originIata).thenComparing(RouteDocument::destinationIata))
                .map(r -> new RouteSummary(r.id(), r.originIata(), r.destinationIata(), r.distanceKm(),
                        r.estimatedFlightTimeMinutes(), r.minimumRangeKm(), r.minimumCapacity(), r.status()))
                .toList();
    }

    @Override
    public List<FlightStats> flightStatsByAircraft() {
        return mongo.findAll(FlightActivity.class).stream().filter(f -> !f.canceled())
                .collect(Collectors.groupingBy(FlightActivity::registration))
                .entrySet().stream()
                .map(e -> new FlightStats(e.getKey(), e.getValue().size(),
                        e.getValue().stream().mapToLong(FlightActivity::minutes).sum()))
                .sorted(Comparator.comparing(FlightStats::aircraftRegistration))
                .toList();
    }
}
