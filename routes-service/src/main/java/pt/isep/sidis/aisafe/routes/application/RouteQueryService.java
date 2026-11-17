package pt.isep.sidis.aisafe.routes.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.routes.domain.FlightRouteRepository;
import pt.isep.sidis.aisafe.routes.domain.RouteId;
import pt.isep.sidis.aisafe.routes.domain.RouteNotFoundException;
import pt.isep.sidis.aisafe.routes.domain.RouteSearchCriteria;
import pt.isep.sidis.aisafe.routes.infrastructure.InstanceProperties;

import java.util.Comparator;
import java.util.List;

/**
 * Consultas de rotas (US111, US113, US114 e a rede usada em US209, US214–US216) sobre os dados desta instância.
 *
 * <p>Fase 0 do A2: o fan-out síncrono para os pares (A1) foi retirado. Na versão final (CQRS) as leituras são
 * servidas por uma projeção em MongoDB que cada instância monta a partir de <b>todos</b> os eventos
 * {@code routes.route.*}.</p>
 */
@Service
public class RouteQueryService {

    private final FlightRouteRepository repository;
    private final String replicaId;

    public RouteQueryService(FlightRouteRepository repository, InstanceProperties instance) {
        this.repository = repository;
        this.replicaId = instance.id();
    }

    /** US113 — rota pelo id. */
    @Transactional(readOnly = true)
    public Aggregated<RouteView> find(String id) {
        RouteId routeId = new RouteId(id);
        RouteView view = repository.findById(routeId.value()).map(RouteView::of)
                .orElseThrow(() -> new RouteNotFoundException(routeId.value(), List.of()));
        return Aggregated.local(view, replicaId);
    }

    /** US111 — histórico de alterações da rota. */
    @Transactional(readOnly = true)
    public Aggregated<List<HistoryView>> history(String id) {
        RouteId routeId = new RouteId(id);
        List<HistoryView> history = repository.findById(routeId.value())
                .map(r -> r.getHistory().stream().map(HistoryView::of).toList())
                .orElseThrow(() -> new RouteNotFoundException(routeId.value(), List.of()));
        return Aggregated.local(history, replicaId);
    }

    /** Pesquisa ordenada por origem e destino. */
    @Transactional(readOnly = true)
    public Aggregated<List<RouteView>> search(RouteSearchCriteria criteria) {
        List<RouteView> result = repository.search(criteria).stream().map(RouteView::of)
                .sorted(Comparator.comparing(RouteView::originIata).thenComparing(RouteView::destinationIata))
                .toList();
        return Aggregated.local(result, replicaId);
    }
}
