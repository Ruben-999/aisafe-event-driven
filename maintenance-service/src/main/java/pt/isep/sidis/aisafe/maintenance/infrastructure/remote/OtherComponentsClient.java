package pt.isep.sidis.aisafe.maintenance.infrastructure.remote;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import pt.isep.sidis.aisafe.maintenance.application.RemoteData.AircraftInfo;
import pt.isep.sidis.aisafe.maintenance.application.RemoteData.AircraftModelInfo;
import pt.isep.sidis.aisafe.maintenance.application.RemoteData.FlightStats;
import pt.isep.sidis.aisafe.maintenance.infrastructure.peers.ReplicaProperties;
import pt.isep.sidis.aisafe.maintenance.infrastructure.resilience.CircuitBreaker;
import pt.isep.sidis.aisafe.maintenance.infrastructure.tls.HttpClients;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Chamadas do Maintenance a outros componentes (contratos em docs/Contratos-API.md §1 e §4), cada um com round robin,
 * failover e circuit breaker do lado de quem chama (sem load balancer central):
 * <ul>
 *   <li>Aircraft: aeronave, modelo, alteração de estado (passo remoto das Sagas) e frota (alertas);</li>
 *   <li>Flight Ops: horas de voo por aeronave (alertas por horas de voo).</li>
 * </ul>
 * Um 4xx do componente chega como {@code RemoteRejectionException}; nenhuma réplica a responder, como
 * {@code DependencyUnavailableException} (503).
 */
@Component
public class OtherComponentsClient {

    private static final ParameterizedTypeReference<List<FlightStats>> STATS = new ParameterizedTypeReference<>() {};
    private static final int FLEET_PAGE_SIZE = 100; // máximo aceite pelo Aircraft

    private final ReplicatedComponentClient aircraft;
    private final ReplicatedComponentClient flightOps;

    public OtherComponentsClient(RemoteComponentsProperties remote, ReplicaProperties replica, HttpClients httpClients,
                                 Clock clock) {
        var rest = httpClients.restClient(remote.readTimeout());
        this.aircraft = new ReplicatedComponentClient("Aircraft", remote.aircraft(), rest,
                new CircuitBreaker(replica.failureThreshold(), replica.openDuration(), clock));
        this.flightOps = new ReplicatedComponentClient("Flight Operations", remote.flightOps(), rest,
                new CircuitBreaker(replica.failureThreshold(), replica.openDuration(), clock));
    }

    /** Aeronave no Aircraft (onde quer que esteja guardada); vazio se não existir em nenhuma réplica. */
    public Optional<AircraftInfo> findAircraft(String registration) {
        return aircraft.call("find aircraft", (rest, base) -> {
            try {
                return Optional.ofNullable(rest.get().uri(base + "/api/aircrafts/{reg}", registration)
                        .retrieve().body(AircraftInfo.class));
            } catch (HttpClientErrorException.NotFound e) {
                return Optional.empty();
            }
        });
    }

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

    /** Muda o estado da aeronave (optimistic locking com a versão lida). 409 se a versão estiver desatualizada. */
    public AircraftInfo changeAircraftStatus(String registration, String status, Long version) {
        return aircraft.call("change aircraft status", (rest, base) -> rest.patch()
                .uri(base + "/api/aircrafts/{reg}/status", registration)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("status", status, "version", version == null ? 0 : version))
                .retrieve().body(AircraftInfo.class));
    }

    /** Frota completa (todos os shards do Aircraft), lida página a página. */
    public List<AircraftInfo> fleet() {
        List<AircraftInfo> all = new ArrayList<>();
        int page = 0;
        int totalPages;
        do {
            int current = page;
            FleetPage result = aircraft.call("fleet page " + current, (rest, base) -> rest.get()
                    .uri(base + "/api/aircrafts?page={page}&size={size}", current, FLEET_PAGE_SIZE)
                    .retrieve().body(FleetPage.class));
            if (result == null) break;
            if (result.embedded() != null && result.embedded().aircrafts() != null) {
                all.addAll(result.embedded().aircrafts());
            }
            totalPages = result.page() == null ? 1 : result.page().totalPages();
            page++;
        } while (page < totalPages);
        return all;
    }

    public List<FlightStats> flightStatsByAircraft() {
        List<FlightStats> result = flightOps.call("flight stats by aircraft", (rest, base) -> rest.get()
                .uri(base + "/api/scheduled-flights/stats/by-aircraft").retrieve().body(STATS));
        return result == null ? List.of() : result;
    }

    /** Página HAL do Aircraft ({@code _embedded.aircrafts[]}, {@code page.totalPages}). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record FleetPage(@JsonProperty("_embedded") Embedded embedded, PageMeta page) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Embedded(List<AircraftInfo> aircrafts) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record PageMeta(int totalPages) {}
}
