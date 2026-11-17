package pt.isep.sidis.aisafe.routes.application.network;

import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;

/** US214 — rotas mais usadas primeiro (nº de voos agendados, vindo do Flight Ops); desempate por distância. */
@Component
public class PopularitySortStrategy implements RouteSortStrategy {

    @Override
    public String key() {
        return "popularity";
    }

    @Override
    public boolean needsUsage() {
        return true;
    }

    @Override
    public List<RouteUsage> sort(List<RouteUsage> routes) {
        return routes.stream()
                .sorted(Comparator.comparingLong((RouteUsage u) -> u.usageCount() == null ? 0 : u.usageCount()).reversed()
                        .thenComparing(Comparator.comparingDouble((RouteUsage u) -> u.route().distanceKm()).reversed()))
                .toList();
    }
}
