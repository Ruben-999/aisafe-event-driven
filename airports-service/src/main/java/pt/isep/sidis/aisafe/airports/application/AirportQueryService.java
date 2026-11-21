package pt.isep.sidis.aisafe.airports.application;

import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import pt.isep.sidis.aisafe.airports.domain.AirportNotFoundException;
import pt.isep.sidis.aisafe.airports.domain.AirportSearchCriteria;
import pt.isep.sidis.aisafe.airports.domain.IataCode;
import pt.isep.sidis.aisafe.airports.infrastructure.InstanceProperties;
import pt.isep.sidis.aisafe.airports.query.AirportDocument;
import pt.isep.sidis.aisafe.messaging.ConditionalOnQuerySide;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Lado de leitura (US107, US108): tudo servido pela projeção {@code airport_view} no MongoDB desta instância.
 * Qualquer instância responde a qualquer leitura, porque todas recebem todos os eventos. Consistência eventual: uma
 * escrita acabada de aceitar aparece aqui uns milissegundos depois.
 */
@Service
@ConditionalOnQuerySide
public class AirportQueryService {

    private final MongoTemplate mongo;
    private final String instanceId;

    public AirportQueryService(MongoTemplate mongo, InstanceProperties instance) {
        this.mongo = mongo;
        this.instanceId = instance.id();
    }

    /** US107 — aeroporto pelo código IATA. */
    public Aggregated<AirportView> find(String iata) {
        IataCode code = new IataCode(iata);
        AirportDocument doc = mongo.findById(code.value(), AirportDocument.class);
        if (doc == null) {
            throw new AirportNotFoundException(code.value(), List.of());
        }
        return Aggregated.local(doc.toView(), instanceId);
    }

    /** US108 — pesquisa por nome, cidade e/ou país ("contém", sem diferenciar maiúsculas), ordenada por IATA. */
    public Aggregated<List<AirportView>> search(AirportSearchCriteria c) {
        Criteria criteria = new Criteria();
        if (c.name() != null) criteria = criteria.and("nameLower").regex(contains(c.name()));
        if (c.city() != null) criteria = criteria.and("cityLower").regex(contains(c.city()));
        if (c.country() != null) criteria = criteria.and("countryLower").regex(contains(c.country()));
        List<AirportView> result = mongo.find(Query.query(criteria).with(Sort.by("_id")), AirportDocument.class)
                .stream().map(AirportDocument::toView).toList();
        return Aggregated.local(result, instanceId);
    }

    private static String contains(String text) {
        return ".*" + Pattern.quote(text.toLowerCase()) + ".*";
    }
}
