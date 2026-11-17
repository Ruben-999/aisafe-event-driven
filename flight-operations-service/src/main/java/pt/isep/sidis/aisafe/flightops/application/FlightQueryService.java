package pt.isep.sidis.aisafe.flightops.application;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import pt.isep.sidis.aisafe.flightops.domain.NotFoundException;
import pt.isep.sidis.aisafe.flightops.infrastructure.InstanceProperties;
import pt.isep.sidis.aisafe.flightops.query.FlightProjector.FlightDocument;
import pt.isep.sidis.aisafe.messaging.ConditionalOnQuerySide;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Leituras de voos (voo por id, US213 voos de uma aeronave) servidas pela projeção {@code flight_view} em MongoDB.
 * Corre nas instâncias {@code flightops-qry}, que não têm PostgreSQL: a escala das leituras é independente da escrita.
 */
@Service
@ConditionalOnQuerySide
public class FlightQueryService {

    private final MongoTemplate mongo;
    private final String instanceId;

    public FlightQueryService(MongoTemplate mongo, InstanceProperties instance) {
        this.mongo = mongo;
        this.instanceId = instance.id();
    }

    public Aggregated<FlightView> find(String id) {
        String key = validId(id);
        FlightDocument doc = mongo.findById(key, FlightDocument.class);
        if (doc == null) throw new NotFoundException("Scheduled flight '" + key + "'", List.of());
        return Aggregated.local(doc.view(), instanceId);
    }

    /** Voos de uma aeronave, por ordem de partida. */
    public Aggregated<List<FlightView>> byAircraft(String registration) {
        List<FlightView> result = mongo.find(Query.query(Criteria.where("aircraftRegistration").is(normalize(registration))),
                        FlightDocument.class).stream().map(FlightDocument::view)
                .sorted(Comparator.comparing(FlightView::departure).thenComparing(FlightView::id)).toList();
        return Aggregated.local(result, instanceId);
    }

    /** Todos os voos (para as estatísticas). */
    public List<FlightView> all() {
        return mongo.findAll(FlightDocument.class).stream().map(FlightDocument::view).toList();
    }

    static String normalize(String registration) {
        if (registration == null || registration.isBlank()) {
            throw new IllegalArgumentException("Aircraft registration is required.");
        }
        return registration.trim().toUpperCase();
    }

    public static String validId(String id) {
        try {
            return UUID.fromString(id == null ? "" : id.trim()).toString();
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid scheduled flight id (expected a UUID): " + id);
        }
    }
}
