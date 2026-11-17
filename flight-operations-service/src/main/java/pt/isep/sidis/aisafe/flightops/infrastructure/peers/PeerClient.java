package pt.isep.sidis.aisafe.flightops.infrastructure.peers;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import pt.isep.sidis.aisafe.flightops.application.FlightStats;
import pt.isep.sidis.aisafe.flightops.application.FlightView;
import pt.isep.sidis.aisafe.flightops.infrastructure.tls.HttpClients;

import java.util.List;
import java.util.Optional;

/**
 * Cliente HTTP para a API interna (/internal/**) das réplicas pares do Flight Ops. Devolve só os dados do shard do
 * par (nunca reencaminhados → sem ciclos); as estatísticas vêm já agregadas por cada par, para não transferir todos
 * os voos.
 */
@Component
public class PeerClient {

    private static final ParameterizedTypeReference<List<FlightView>> FLIGHTS = new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<List<FlightStats.ByAircraft>> BY_AIRCRAFT = new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<List<FlightStats.ByRoute>> BY_ROUTE = new ParameterizedTypeReference<>() {};

    private final RestClient rest;

    public PeerClient(HttpClients httpClients, ReplicaProperties properties) {
        this.rest = httpClients.restClient(properties.readTimeout());
    }

    /** Voo guardado no shard do par; vazio se o par respondeu 404. */
    public Optional<FlightView> findFlight(String peer, String id) {
        try {
            return Optional.ofNullable(rest.get().uri(peer + "/internal/scheduled-flights/{id}", id)
                    .retrieve().body(FlightView.class));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }

    public List<FlightView> flightsOfAircraft(String peer, String registration) {
        List<FlightView> result = rest.get().uri(peer + "/internal/scheduled-flights?aircraft={reg}", registration)
                .retrieve().body(FLIGHTS);
        return result == null ? List.of() : result;
    }

    public List<FlightStats.ByAircraft> statsByAircraft(String peer) {
        List<FlightStats.ByAircraft> result = rest.get().uri(peer + "/internal/scheduled-flights/stats/by-aircraft")
                .retrieve().body(BY_AIRCRAFT);
        return result == null ? List.of() : result;
    }

    public List<FlightStats.ByRoute> statsByRoute(String peer) {
        List<FlightStats.ByRoute> result = rest.get().uri(peer + "/internal/scheduled-flights/stats/by-route")
                .retrieve().body(BY_ROUTE);
        return result == null ? List.of() : result;
    }
}
