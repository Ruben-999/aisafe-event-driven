package pt.isep.sidis.aisafe.routes.application.network;

import org.springframework.stereotype.Component;
import pt.isep.sidis.aisafe.routes.application.RouteView;

import java.util.*;

/**
 * Algoritmo por omissão (US216), igual ao do monólito: pesquisa em largura (BFS) que devolve o(s) itinerário(s)
 * com o menor número de escalas entre origem e destino, sem passar duas vezes pelo mesmo aeroporto.
 */
@Component
public class MinStopsRouteSearch implements RouteSearchStrategy {

    @Override
    public List<Itinerary> search(List<RouteView> activeRoutes, String originIata, String destinationIata) {
        Map<String, List<RouteView>> outgoing = new HashMap<>();
        for (RouteView r : activeRoutes) {
            outgoing.computeIfAbsent(r.originIata(), k -> new ArrayList<>()).add(r);
        }
        List<Itinerary> results = new ArrayList<>();
        Queue<List<RouteView>> queue = new ArrayDeque<>();
        for (RouteView r : outgoing.getOrDefault(originIata, List.of())) {
            queue.add(List.of(r));
        }
        Integer solutionLength = null;
        while (!queue.isEmpty()) {
            List<RouteView> path = queue.poll();
            if (solutionLength != null && path.size() > solutionLength) {
                break; // já há soluções mais curtas
            }
            RouteView last = path.get(path.size() - 1);
            if (last.destinationIata().equals(destinationIata)) {
                results.add(Itinerary.of(path));
                solutionLength = path.size();
                continue;
            }
            if (solutionLength != null) {
                continue;
            }
            Set<String> visited = new HashSet<>();
            visited.add(originIata);
            path.forEach(leg -> visited.add(leg.destinationIata()));
            for (RouteView next : outgoing.getOrDefault(last.destinationIata(), List.of())) {
                if (!visited.contains(next.destinationIata())) {
                    List<RouteView> extended = new ArrayList<>(path);
                    extended.add(next);
                    queue.add(extended);
                }
            }
        }
        return results;
    }
}
