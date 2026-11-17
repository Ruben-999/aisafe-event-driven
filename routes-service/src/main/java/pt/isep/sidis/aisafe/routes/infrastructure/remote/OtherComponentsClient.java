package pt.isep.sidis.aisafe.routes.infrastructure.remote;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import pt.isep.sidis.aisafe.routes.application.AirportInfo;
import pt.isep.sidis.aisafe.routes.application.RouteFlightCount;
import pt.isep.sidis.aisafe.routes.infrastructure.peers.ReplicaProperties;
import pt.isep.sidis.aisafe.routes.infrastructure.resilience.CircuitBreaker;
import pt.isep.sidis.aisafe.routes.infrastructure.tls.HttpClients;

import java.time.Clock;
import java.util.List;
import java.util.Optional;

/**
 * Chamadas do Routes a outros componentes (contratos em docs/Contratos-API.md), cada um com round robin, failover
 * e circuit breaker do lado de quem chama (sem load balancer central):
 * <ul>
 *   <li>Airports: {@code GET /api/airports/{iata}} (US110, US209, US216)</li>
 *   <li>Flight Ops: {@code GET /api/scheduled-flights/stats/by-route} (US214)</li>
 * </ul>
 */
@Component
public class OtherComponentsClient {

    private static final ParameterizedTypeReference<List<RouteFlightCount>> COUNTS = new ParameterizedTypeReference<>() {};

    private final ReplicatedComponentClient airports;
    private final ReplicatedComponentClient flightOps;

    public OtherComponentsClient(RemoteComponentsProperties remote, ReplicaProperties replica, HttpClients httpClients,
                                 Clock clock) {
        var rest = httpClients.restClient(remote.readTimeout());
        this.airports = new ReplicatedComponentClient("Airports", remote.airports(), rest,
                new CircuitBreaker(replica.failureThreshold(), replica.openDuration(), clock));
        this.flightOps = new ReplicatedComponentClient("Flight Operations", remote.flightOps(), rest,
                new CircuitBreaker(replica.failureThreshold(), replica.openDuration(), clock));
    }

    /** Aeroporto no Airports; vazio se o Airports responder 404 (não existe em nenhuma réplica). */
    public Optional<AirportInfo> findAirport(String iata) {
        return airports.call("find airport", (rest, base) -> {
            try {
                return Optional.ofNullable(rest.get().uri(base + "/api/airports/{iata}", iata)
                        .retrieve().body(AirportInfo.class));
            } catch (HttpClientErrorException.NotFound e) {
                return Optional.empty();
            }
        });
    }

    public List<RouteFlightCount> flightsByRoute() {
        List<RouteFlightCount> result = flightOps.call("flights by route", (rest, base) -> rest.get()
                .uri(base + "/api/scheduled-flights/stats/by-route").retrieve().body(COUNTS));
        return result == null ? List.of() : result;
    }
}
