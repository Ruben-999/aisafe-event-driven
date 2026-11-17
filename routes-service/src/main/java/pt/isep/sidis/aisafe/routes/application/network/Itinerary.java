package pt.isep.sidis.aisafe.routes.application.network;

import pt.isep.sidis.aisafe.routes.application.RouteView;

import java.util.List;

/**
 * Read model (US216): rota alternativa entre dois aeroportos, como sequência de rotas existentes (com escalas).
 * Calculado a partir da rede ativa de todos os shards; não é persistido.
 */
public record Itinerary(List<RouteView> legs, int numberOfStops, double totalDistanceKm, int totalFlightTimeMinutes) {

    public static Itinerary of(List<RouteView> legs) {
        if (legs == null || legs.isEmpty()) {
            throw new IllegalArgumentException("An itinerary must have at least one leg.");
        }
        double distance = legs.stream().mapToDouble(RouteView::distanceKm).sum();
        int minutes = legs.stream().mapToInt(RouteView::estimatedFlightTimeMinutes).sum();
        return new Itinerary(List.copyOf(legs), legs.size() - 1, Math.round(distance * 10.0) / 10.0, minutes);
    }
}
