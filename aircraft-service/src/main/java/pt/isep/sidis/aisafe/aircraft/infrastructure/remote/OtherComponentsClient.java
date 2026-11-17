package pt.isep.sidis.aisafe.aircraft.infrastructure.remote;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import pt.isep.sidis.aisafe.aircraft.application.FlightStats;
import pt.isep.sidis.aisafe.aircraft.application.RouteSummary;
import pt.isep.sidis.aisafe.aircraft.infrastructure.peers.ReplicaProperties;
import pt.isep.sidis.aisafe.aircraft.infrastructure.resilience.CircuitBreaker;
import pt.isep.sidis.aisafe.aircraft.infrastructure.tls.HttpClients;

import java.time.Clock;
import java.util.List;

/**
 * Chamadas do Aircraft a outros componentes, segundo os contratos de docs/Contratos-API.md:
 * <ul>
 *   <li>Routes: {@code GET /api/routes/compatible?range=&capacity=} (US203)</li>
 *   <li>Flight Ops: {@code GET /api/scheduled-flights/stats/by-aircraft} (US204, US206)</li>
 * </ul>
 */
@Component
public class OtherComponentsClient {

    private static final ParameterizedTypeReference<List<RouteSummary>> ROUTES = new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<List<FlightStats>> STATS = new ParameterizedTypeReference<>() {};

    private final ReplicatedComponentClient routes;
    private final ReplicatedComponentClient flightOps;

    public OtherComponentsClient(RemoteComponentsProperties remote, ReplicaProperties replica, HttpClients httpClients,
                                 Clock clock) {
        var rest = httpClients.restClient(remote.readTimeout());
        this.routes = new ReplicatedComponentClient("Routes", remote.routes(), rest,
                new CircuitBreaker(replica.failureThreshold(), replica.openDuration(), clock));
        this.flightOps = new ReplicatedComponentClient("Flight Operations", remote.flightOps(), rest,
                new CircuitBreaker(replica.failureThreshold(), replica.openDuration(), clock));
    }

    public List<RouteSummary> compatibleRoutes(double range, int capacity) {
        List<RouteSummary> result = routes.call("compatible routes", (rest, base) -> rest.get()
                .uri(base + "/api/routes/compatible?range={range}&capacity={capacity}", range, capacity)
                .retrieve().body(ROUTES));
        return result == null ? List.of() : result;
    }

    public List<FlightStats> flightStatsByAircraft() {
        List<FlightStats> result = flightOps.call("flight stats by aircraft", (rest, base) -> rest.get()
                .uri(base + "/api/scheduled-flights/stats/by-aircraft")
                .retrieve().body(STATS));
        return result == null ? List.of() : result;
    }
}
