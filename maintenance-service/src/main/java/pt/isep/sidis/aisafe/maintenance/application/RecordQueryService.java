package pt.isep.sidis.aisafe.maintenance.application;

import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import pt.isep.sidis.aisafe.maintenance.application.RemoteData.AircraftInfo;
import pt.isep.sidis.aisafe.maintenance.domain.NotFoundException;
import pt.isep.sidis.aisafe.maintenance.domain.RecordSearchCriteria;
import pt.isep.sidis.aisafe.maintenance.infrastructure.InstanceProperties;
import pt.isep.sidis.aisafe.maintenance.query.ReadModels.FleetDocument;
import pt.isep.sidis.aisafe.maintenance.query.ReadModels.FlightDocument;
import pt.isep.sidis.aisafe.maintenance.query.ReadModels.HistoryDocument;
import pt.isep.sidis.aisafe.maintenance.query.ReadModels.RecordDocument;
import pt.isep.sidis.aisafe.maintenance.query.ReadModels.TemplateDocument;
import pt.isep.sidis.aisafe.messaging.ConditionalOnQuerySide;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Lado de leitura do Maintenance: tudo servido pelas projeções em MongoDB desta instância (qualquer instância
 * responde a qualquer leitura). Inclui o <b>histórico</b> de um registo e o seu estado num instante passado —
 * possível porque cada evento leva o estado completo depois de acontecer.
 */
@Service
@ConditionalOnQuerySide
public class RecordQueryService {

    private final MongoTemplate mongo;
    private final String instanceId;

    public RecordQueryService(MongoTemplate mongo, InstanceProperties instance) {
        this.mongo = mongo;
        this.instanceId = instance.id();
    }

    public record HistoryEntry(long version, String event, Instant occurredAt, String producer, String correlationId,
                               RecordView state) {}

    public Aggregated<RecordView> find(String id) {
        String key = validId(id);
        RecordDocument doc = mongo.findById(key, RecordDocument.class);
        if (doc == null) throw new NotFoundException("Maintenance record '" + key + "'", List.of());
        return Aggregated.local(doc.view(), instanceId);
    }

    /** Estado do registo no instante {@code at} (o do último evento até lá). */
    public Aggregated<RecordView> findAt(String id, Instant at) {
        String key = validId(id);
        HistoryDocument last = mongo.findOne(Query.query(Criteria.where("recordId").is(key).and("occurredAt").lte(at))
                .with(Sort.by(Sort.Direction.DESC, "version")).limit(1), HistoryDocument.class);
        if (last == null) {
            throw new NotFoundException("Maintenance record '" + key + "' at " + at, List.of());
        }
        return Aggregated.local(last.state(), instanceId);
    }

    /** Todos os eventos de um registo, por ordem (auditoria). */
    public Aggregated<List<HistoryEntry>> history(String id) {
        String key = validId(id);
        List<HistoryEntry> entries = mongo.find(Query.query(Criteria.where("recordId").is(key))
                        .with(Sort.by("version")), HistoryDocument.class).stream()
                .map(h -> new HistoryEntry(h.version(), h.eventType(), h.occurredAt(), h.producer(), h.correlationId(), h.state()))
                .toList();
        if (entries.isEmpty()) throw new NotFoundException("Maintenance record '" + key + "'", List.of());
        return Aggregated.local(entries, instanceId);
    }

    /** Pesquisa (mais recentes primeiro). */
    public Aggregated<List<RecordView>> search(RecordSearchCriteria c) {
        Criteria criteria = new Criteria();
        if (c.aircraft() != null && !c.aircraft().isBlank()) criteria = criteria.and("view.aircraftRegistration").is(c.aircraft().trim().toUpperCase());
        if (c.component() != null) criteria = criteria.and("view.component").is(c.component().name());
        if (c.status() != null) criteria = criteria.and("view.status").is(c.status().name());
        if (c.from() != null || c.to() != null) {
            Criteria date = Criteria.where("view.startDate");
            if (c.from() != null) date = date.gte(c.from());
            if (c.to() != null) date = date.lte(c.to());
            criteria = new Criteria().andOperator(criteria, date);
        }
        List<RecordView> result = mongo.find(Query.query(criteria), RecordDocument.class).stream()
                .map(RecordDocument::view)
                .sorted(Comparator.comparing(RecordView::startDate).reversed().thenComparing(RecordView::id))
                .toList();
        return Aggregated.local(result, instanceId);
    }

    public List<TemplateState> templates() {
        return mongo.find(new Query().with(Sort.by("template.name")), TemplateDocument.class).stream()
                .map(TemplateDocument::template).toList();
    }

    public TemplateState template(String id) {
        TemplateDocument doc = mongo.findById(id, TemplateDocument.class);
        if (doc == null) throw new NotFoundException("Maintenance template '" + id + "'", List.of());
        return doc.template();
    }

    public List<AircraftInfo> fleet() {
        return mongo.findAll(FleetDocument.class).stream()
                .map(f -> new AircraftInfo(f.registration(), f.modelName(), f.status(), f.version())).toList();
    }

    public boolean aircraftKnown(String registration) {
        return mongo.findById(registration.trim().toUpperCase(), FleetDocument.class) != null;
    }

    /** Horas de voo por aeronave (voos não cancelados), da projeção dos eventos do Flight Ops. */
    public Map<String, Double> flightHoursByAircraft() {
        return mongo.findAll(FlightDocument.class).stream()
                .filter(f -> !"CANCELED".equalsIgnoreCase(f.status()))
                .collect(Collectors.groupingBy(FlightDocument::registration, Collectors.summingDouble(f -> f.minutes() / 60.0)));
    }

    public static String validId(String id) {
        try {
            return UUID.fromString(id == null ? "" : id.trim()).toString();
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid maintenance record id (expected a UUID): " + id);
        }
    }
}
