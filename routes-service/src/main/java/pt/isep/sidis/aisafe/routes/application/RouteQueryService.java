package pt.isep.sidis.aisafe.routes.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.routes.domain.FlightRouteRepository;
import pt.isep.sidis.aisafe.routes.domain.RouteId;
import pt.isep.sidis.aisafe.routes.domain.RouteNotFoundException;
import pt.isep.sidis.aisafe.routes.domain.RouteSearchCriteria;
import pt.isep.sidis.aisafe.routes.infrastructure.peers.PeerClient;
import pt.isep.sidis.aisafe.routes.infrastructure.peers.PeerFanOut;
import pt.isep.sidis.aisafe.routes.infrastructure.peers.ReplicaProperties;

import java.util.*;

/**
 * Consultas de rotas com <b>reencaminhamento peer-to-peer</b> (enunciado, estratégia 2):
 * <ul>
 *   <li>rota por id (US113) e histórico (US111): shard local; se não estiver aqui, pergunta a todos os pares em
 *       paralelo e devolve a resposta de quem a tem;</li>
 *   <li>pesquisas (US114, US209 e a rede usada em US214–US216, US203, US210): resultado local ∪ resultado de
 *       todos os pares, ordenado.</li>
 * </ul>
 * Se algum par não responder, a resposta é dada na mesma e marcada como parcial (AP).
 */
@Service
public class RouteQueryService {

    private static final Logger log = LoggerFactory.getLogger(RouteQueryService.class);

    private final FlightRouteRepository repository;
    private final PeerClient peerClient;
    private final PeerFanOut fanOut;
    private final String replicaId;

    public RouteQueryService(FlightRouteRepository repository, PeerClient peerClient, PeerFanOut fanOut,
                             ReplicaProperties replica) {
        this.repository = repository;
        this.peerClient = peerClient;
        this.fanOut = fanOut;
        this.replicaId = replica.id();
    }

    /** US113 — rota pelo id, onde quer que esteja guardada. */
    public Aggregated<RouteView> find(String id) {
        RouteId routeId = new RouteId(id);
        Optional<RouteView> local = findLocal(routeId);
        if (local.isPresent()) {
            return Aggregated.local(local.get(), replicaId);
        }
        var remote = fanOut.askAll("find route " + routeId, p -> peerClient.findRoute(p, routeId.value()).orElse(null));
        RouteView found = remote.responses().values().stream().findFirst()
                .orElseThrow(() -> new RouteNotFoundException(routeId.value(), remote.unavailable()));
        log.info("Route {} not stored here; served by peer replica {}", routeId, found.homeReplica());
        return new Aggregated<>(found, remote.unavailable(), found.homeReplica());
    }

    /** US111 — histórico de alterações da rota, onde quer que esteja guardada. */
    public Aggregated<List<HistoryView>> history(String id) {
        RouteId routeId = new RouteId(id);
        Optional<List<HistoryView>> local = historyLocal(routeId);
        if (local.isPresent()) {
            return Aggregated.local(local.get(), replicaId);
        }
        var remote = fanOut.askAll("route history " + routeId, p -> peerClient.history(p, routeId.value()).orElse(null));
        var entry = remote.responses().entrySet().stream().findFirst()
                .orElseThrow(() -> new RouteNotFoundException(routeId.value(), remote.unavailable()));
        return new Aggregated<>(entry.getValue(), remote.unavailable(), null);
    }

    /** Pesquisa em todos os shards (local ∪ pares), ordenada por origem e destino. */
    public Aggregated<List<RouteView>> search(RouteSearchCriteria criteria) {
        Map<String, RouteView> merged = new LinkedHashMap<>();
        searchLocal(criteria).forEach(v -> merged.put(v.pairKey(), v));
        var remote = fanOut.askAll("search routes", p -> peerClient.search(p, criteria));
        for (List<RouteView> peerResult : remote.responses().values()) {
            for (RouteView v : peerResult) {
                // Par origem-destino duplicado em dois shards (só possível se um par estava em baixo na criação):
                // fica a rota mais antiga, a mesma regra em todas as réplicas.
                merged.merge(v.pairKey(), v, (a, b) -> a.createdBefore(b) ? a : b);
            }
        }
        List<RouteView> result = new ArrayList<>(merged.values());
        result.sort(Comparator.comparing(RouteView::originIata).thenComparing(RouteView::destinationIata));
        return new Aggregated<>(result, remote.unavailable(), replicaId);
    }

    // --- Só o shard local (usado pela API interna que os pares chamam) ---

    @Transactional(readOnly = true)
    public Optional<RouteView> findLocal(RouteId id) {
        return repository.findById(id.value()).map(RouteView::of);
    }

    @Transactional(readOnly = true)
    public Optional<List<HistoryView>> historyLocal(RouteId id) {
        return repository.findById(id.value()).map(r -> r.getHistory().stream().map(HistoryView::of).toList());
    }

    @Transactional(readOnly = true)
    public List<RouteView> searchLocal(RouteSearchCriteria criteria) {
        return repository.search(criteria).stream().map(RouteView::of).toList();
    }
}
