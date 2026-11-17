package pt.isep.sidis.aisafe.airports.infrastructure.remote;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import pt.isep.sidis.aisafe.airports.application.AircraftModelInfo;
import pt.isep.sidis.aisafe.airports.application.RouteCount;
import pt.isep.sidis.aisafe.airports.infrastructure.peers.ReplicaProperties;
import pt.isep.sidis.aisafe.airports.infrastructure.resilience.CircuitBreaker;
import pt.isep.sidis.aisafe.airports.infrastructure.tls.HttpClients;

import java.time.Clock;
import java.util.List;
import java.util.Optional;

/**
 * Chamadas do Airports a outros componentes (contratos em docs/Contratos-API.md):
 * <ul>
 *   <li>Aircraft: {@code GET /api/aircraft-models/{modelName}} (US106a)</li>
 *   <li>Routes: {@code GET /api/routes/stats/by-airport} (US210)</li>
 * </ul>
 */
@Component
public class OtherComponentsClient {

    private static final ParameterizedTypeReference<List<RouteCount>> COUNTS = new ParameterizedTypeReference<>() {};

    private final ReplicatedComponentClient aircraft;
    private final ReplicatedComponentClient routes;

    public OtherComponentsClient(RemoteComponentsProperties remote, ReplicaProperties replica, HttpClients httpClients,
                                 Clock clock) {
        var rest = httpClients.restClient(remote.readTimeout());
        this.aircraft = new ReplicatedComponentClient("Aircraft", remote.aircraft(), rest,
                new CircuitBreaker(replica.failureThreshold(), replica.openDuration(), clock));
        this.routes = new ReplicatedComponentClient("Routes", remote.routes(), rest,
                new CircuitBreaker(replica.failureThreshold(), replica.openDuration(), clock));
    }

    /** Modelo do Aircraft; vazio se o Aircraft responder 404 (o modelo não existe em nenhuma réplica). */
    public Optional<AircraftModelInfo> findAircraftModel(String modelName) {
        return aircraft.call("find aircraft model", (rest, base) -> {
            try {
                return Optional.ofNullable(rest.get().uri(base + "/api/aircraft-models/{name}", modelName)
                        .retrieve().body(AircraftModelInfo.class));
            } catch (HttpClientErrorException.NotFound e) {
                return Optional.empty();
            }
        });
    }

    public List<RouteCount> routeCountsByAirport() {
        List<RouteCount> result = routes.call("route counts by airport", (rest, base) -> rest.get()
                .uri(base + "/api/routes/stats/by-airport").retrieve().body(COUNTS));
        return result == null ? List.of() : result;
    }
}
