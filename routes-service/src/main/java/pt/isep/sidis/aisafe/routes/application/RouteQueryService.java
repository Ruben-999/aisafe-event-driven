package pt.isep.sidis.aisafe.routes.application;

import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import pt.isep.sidis.aisafe.messaging.ConditionalOnQuerySide;
import pt.isep.sidis.aisafe.routes.domain.RouteId;
import pt.isep.sidis.aisafe.routes.domain.RouteNotFoundException;
import pt.isep.sidis.aisafe.routes.domain.RouteSearchCriteria;
import pt.isep.sidis.aisafe.routes.domain.RouteStatus;
import pt.isep.sidis.aisafe.routes.infrastructure.InstanceProperties;
import pt.isep.sidis.aisafe.routes.query.RouteDocument;

import java.util.List;

/**
 * Lado de leitura (US111, US113, US114 e a rede usada em US209, US214–US216): tudo servido pela projeção
 * {@code route_view} no MongoDB desta instância. Qualquer instância responde a qualquer leitura, porque todas recebem
 * todos os eventos. Consistência eventual: uma escrita acabada de aceitar aparece aqui uns milissegundos depois.
 */
@Service
@ConditionalOnQuerySide
public class RouteQueryService {

    private final MongoTemplate mongo;
    private final String instanceId;

    public RouteQueryService(MongoTemplate mongo, InstanceProperties instance) {
        this.mongo = mongo;
        this.instanceId = instance.id();
    }

    /** US113 — rota pelo id. */
    public Aggregated<RouteView> find(String id) {
        return Aggregated.local(document(id).toView(), instanceId);
    }

    /** US111 — histórico de alterações da rota. */
    public Aggregated<List<HistoryView>> history(String id) {
        return Aggregated.local(document(id).history(), instanceId);
    }

    /** Pesquisa ordenada por origem e destino. */
    public Aggregated<List<RouteView>> search(RouteSearchCriteria c) {
        Criteria criteria = new Criteria();
        if (c.origin() != null) criteria = criteria.and("originIata").is(c.origin());
        if (c.destination() != null) criteria = criteria.and("destinationIata").is(c.destination());
        if (c.airport() != null) {
            criteria = criteria.orOperator(Criteria.where("originIata").is(c.airport()),
                    Criteria.where("destinationIata").is(c.airport()));
        }
        if (c.activeOnly()) criteria = criteria.and("status").is(RouteStatus.ACTIVE.name());
        if (c.maxRangeKm() != null) criteria = criteria.and("minimumRangeKm").lte(c.maxRangeKm());
        if (c.maxCapacity() != null) criteria = criteria.and("minimumCapacity").lte(c.maxCapacity());
        List<RouteView> result = mongo.find(Query.query(criteria).with(Sort.by("originIata", "destinationIata")),
                RouteDocument.class).stream().map(RouteDocument::toView).toList();
        return Aggregated.local(result, instanceId);
    }

    private RouteDocument document(String id) {
        RouteId routeId = new RouteId(id);
        RouteDocument doc = mongo.findById(routeId.value(), RouteDocument.class);
        if (doc == null) {
            throw new RouteNotFoundException(routeId.value(), List.of());
        }
        return doc;
    }
}
