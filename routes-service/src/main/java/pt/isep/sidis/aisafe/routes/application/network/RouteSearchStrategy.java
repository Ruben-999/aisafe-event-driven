package pt.isep.sidis.aisafe.routes.application.network;

import pt.isep.sidis.aisafe.routes.application.RouteView;

import java.util.List;

/** Padrão Strategy (US216): algoritmo de procura de itinerários na rede ativa. */
public interface RouteSearchStrategy {

    List<Itinerary> search(List<RouteView> activeRoutes, String originIata, String destinationIata);
}
