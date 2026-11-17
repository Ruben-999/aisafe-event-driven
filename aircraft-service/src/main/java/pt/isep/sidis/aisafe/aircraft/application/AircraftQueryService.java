package pt.isep.sidis.aisafe.aircraft.application;

import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftModelNotFoundException;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftNotFoundException;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftSearchCriteria;
import pt.isep.sidis.aisafe.aircraft.domain.RegistrationNumber;
import pt.isep.sidis.aisafe.aircraft.infrastructure.InstanceProperties;
import pt.isep.sidis.aisafe.aircraft.query.AircraftDocument;
import pt.isep.sidis.aisafe.aircraft.query.ModelDocument;
import pt.isep.sidis.aisafe.messaging.ConditionalOnQuerySide;

import java.time.LocalDate;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Lado de leitura (US103, US104, US205 e modelos): tudo servido pelas projeções em MongoDB desta instância.
 * Qualquer instância responde a qualquer leitura, porque todas recebem todos os eventos — acabou o fan-out do A1.
 * Consistência eventual: uma escrita acabada de aceitar aparece aqui uns milissegundos depois.
 */
@Service
@ConditionalOnQuerySide
public class AircraftQueryService {

    private final MongoTemplate mongo;
    private final String instanceId;

    public AircraftQueryService(MongoTemplate mongo, InstanceProperties instance) {
        this.mongo = mongo;
        this.instanceId = instance.id();
    }

    /** US103 — aeronave pela matrícula. */
    public Aggregated<AircraftView> find(String registration) {
        RegistrationNumber reg = new RegistrationNumber(registration);
        AircraftDocument doc = mongo.findById(reg.value(), AircraftDocument.class);
        if (doc == null) {
            throw new AircraftNotFoundException(reg.value(), List.of());
        }
        return Aggregated.local(doc.toView(), instanceId);
    }

    /** US104 — pesquisa por modelo, estado e/ou ano de fabrico, ordenada por matrícula. */
    public Aggregated<List<AircraftView>> search(AircraftSearchCriteria c) {
        Criteria criteria = new Criteria();
        if (c.modelName() != null) {
            criteria = criteria.and("modelName").regex("^" + Pattern.quote(c.modelName()) + "$", "i");
        }
        if (c.status() != null) {
            criteria = criteria.and("status").is(c.status().name());
        }
        if (c.year() != null) {
            criteria = criteria.and("manufacturingDate").gte(LocalDate.of(c.year(), 1, 1)).lte(LocalDate.of(c.year(), 12, 31));
        }
        List<AircraftView> result = mongo.find(Query.query(criteria).with(Sort.by("_id")), AircraftDocument.class)
                .stream().map(AircraftDocument::toView).toList();
        return Aggregated.local(result, instanceId);
    }

    public Aggregated<AircraftModelState> findModel(String modelName) {
        if (modelName == null || modelName.isBlank()) {
            throw new IllegalArgumentException("Model name is required.");
        }
        ModelDocument doc = mongo.findById(modelName.trim(), ModelDocument.class);
        if (doc == null) {
            throw new AircraftModelNotFoundException(modelName);
        }
        return Aggregated.local(doc.toState(), instanceId);
    }

    public Aggregated<List<AircraftModelState>> listModels() {
        return Aggregated.local(mongo.find(new Query().with(Sort.by("_id")), ModelDocument.class).stream()
                .map(ModelDocument::toState).toList(), instanceId);
    }
}
