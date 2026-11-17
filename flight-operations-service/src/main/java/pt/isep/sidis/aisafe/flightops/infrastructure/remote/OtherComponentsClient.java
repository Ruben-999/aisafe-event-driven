package pt.isep.sidis.aisafe.flightops.infrastructure.remote;

import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import pt.isep.sidis.aisafe.flightops.application.RemoteData.AircraftInfo;
import pt.isep.sidis.aisafe.flightops.application.RemoteData.AircraftModelInfo;
import pt.isep.sidis.aisafe.flightops.application.RemoteData.AirportInfo;
import pt.isep.sidis.aisafe.flightops.application.RemoteData.RouteInfo;
import pt.isep.sidis.aisafe.flightops.infrastructure.peers.ReplicaProperties;
import pt.isep.sidis.aisafe.flightops.infrastructure.resilience.CircuitBreaker;
import pt.isep.sidis.aisafe.flightops.infrastructure.tls.HttpClients;

import java.time.Clock;
import java.util.Optional;

/**
 * Chamadas do Flight Ops a outros componentes (contratos em docs/Contratos-API.md §1–§3), cada um com round robin,
 * failover e circuit breaker do lado de quem chama (sem load balancer central):
 * <ul>
 *   <li>Aircraft: aeronave (estado, modelo, lugares) e modelo (alcance);</li>
 *   <li>Routes: rota (estado, requisitos, duração, origem e destino);</li>
 *   <li>Airports: estado do aeroporto e modelos certificados.</li>
 * </ul>
 * Vazio = 404 do componente (não existe em nenhuma réplica dele). Outro 4xx chega como
 * {@code RemoteRejectionException}; nenhuma réplica a responder, como {@code DependencyUnavailableException} (503).
 */
@Component
public class OtherComponentsClient {

    private final ReplicatedComponentClient aircraft;
    private final ReplicatedComponentClient routes;
    private final ReplicatedComponentClient airports;

    public OtherComponentsClient(RemoteComponentsProperties remote, ReplicaProperties replica, HttpClients httpClients,
                                 Clock clock) {
        var rest = httpClients.restClient(remote.readTimeout());
        this.aircraft = new ReplicatedComponentClient("Aircraft", remote.aircraft(), rest,
                new CircuitBreaker(replica.failureThreshold(), replica.openDuration(), clock));
        this.routes = new ReplicatedComponentClient("Routes", remote.routes(), rest,
                new CircuitBreaker(replica.failureThreshold(), replica.openDuration(), clock));
        this.airports = new ReplicatedComponentClient("Airports", remote.airports(), rest,
                new CircuitBreaker(replica.failureThreshold(), replica.openDuration(), clock));
    }

    public Optional<AircraftInfo> findAircraft(String registration) {
        return aircraft.call("find aircraft", (rest, base) -> get(rest, base + "/api/aircrafts/{id}", registration, AircraftInfo.class));
    }

    public Optional<AircraftModelInfo> findAircraftModel(String modelName) {
        return aircraft.call("find aircraft model", (rest, base) -> get(rest, base + "/api/aircraft-models/{id}", modelName, AircraftModelInfo.class));
    }

    public Optional<RouteInfo> findRoute(String routeId) {
        return routes.call("find route", (rest, base) -> get(rest, base + "/api/routes/{id}", routeId, RouteInfo.class));
    }

    public Optional<AirportInfo> findAirport(String iata) {
        return airports.call("find airport", (rest, base) -> get(rest, base + "/api/airports/{id}", iata, AirportInfo.class));
    }

    private static <T> Optional<T> get(RestClient rest, String uri, String id, Class<T> type) {
        try {
            return Optional.ofNullable(rest.get().uri(uri, id).retrieve().body(type));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }
}
