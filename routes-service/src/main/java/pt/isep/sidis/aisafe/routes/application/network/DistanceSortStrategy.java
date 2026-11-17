package pt.isep.sidis.aisafe.routes.application.network;

import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;

/** US214 — rotas mais longas primeiro. Só usa dados do Routes (não depende do Flight Ops). */
@Component
public class DistanceSortStrategy implements RouteSortStrategy {

    @Override
    public String key() {
        return "distance";
    }

    @Override
    public boolean needsUsage() {
        return false;
    }

    @Override
    public List<RouteUsage> sort(List<RouteUsage> routes) {
        return routes.stream()
                .sorted(Comparator.comparingDouble((RouteUsage u) -> u.route().distanceKm()).reversed())
                .toList();
    }
}
