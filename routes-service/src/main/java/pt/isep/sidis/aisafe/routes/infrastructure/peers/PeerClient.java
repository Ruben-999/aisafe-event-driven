package pt.isep.sidis.aisafe.routes.infrastructure.peers;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;
import pt.isep.sidis.aisafe.routes.application.HistoryView;
import pt.isep.sidis.aisafe.routes.application.RemoteRejectionException;
import pt.isep.sidis.aisafe.routes.application.RouteUpdate;
import pt.isep.sidis.aisafe.routes.application.RouteView;
import pt.isep.sidis.aisafe.routes.domain.RouteSearchCriteria;
import pt.isep.sidis.aisafe.routes.infrastructure.tls.HttpClients;

import java.net.URI;
import java.util.List;
import java.util.Optional;

/**
 * Cliente HTTP para a API interna (/internal/**) das réplicas pares do Routes. Os pares respondem só com os dados
 * do seu shard e nunca reencaminham (sem ciclos). Com TLS ligado, a ligação é mTLS.
 */
@Component
public class PeerClient {

    private static final ParameterizedTypeReference<List<RouteView>> ROUTE_LIST = new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<List<HistoryView>> HISTORY = new ParameterizedTypeReference<>() {};

    private final RestClient rest;

    public PeerClient(HttpClients httpClients, ReplicaProperties properties) {
        this.rest = httpClients.restClient(properties.readTimeout());
    }

    /** Rota guardada no shard do par; vazio se o par respondeu 404. */
    public Optional<RouteView> findRoute(String peer, String id) {
        try {
            return Optional.ofNullable(rest.get().uri(peer + "/internal/routes/{id}", id).retrieve().body(RouteView.class));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }

    /** Histórico de uma rota do shard do par; vazio se o par não a tem. */
    public Optional<List<HistoryView>> history(String peer, String id) {
        try {
            return Optional.ofNullable(rest.get().uri(peer + "/internal/routes/{id}/history", id).retrieve().body(HISTORY));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }

    public List<RouteView> search(String peer, RouteSearchCriteria c) {
        URI uri = UriComponentsBuilder.fromUriString(peer + "/internal/routes")
                .queryParamIfPresent("origin", Optional.ofNullable(c.origin()))
                .queryParamIfPresent("destination", Optional.ofNullable(c.destination()))
                .queryParamIfPresent("airport", Optional.ofNullable(c.airport()))
                .queryParam("activeOnly", c.activeOnly())
                .queryParamIfPresent("maxRangeKm", Optional.ofNullable(c.maxRangeKm()))
                .queryParamIfPresent("maxCapacity", Optional.ofNullable(c.maxCapacity()))
                .encode().build().toUri();
        List<RouteView> result = rest.get().uri(uri).retrieve().body(ROUTE_LIST);
        return result == null ? List.of() : result;
    }

    /**
     * Reencaminha uma alteração para o par. Vazio se o par não tem a rota (404); se a tem mas recusa (400, 409),
     * a recusa é devolvida ao cliente sem alteração.
     */
    public Optional<RouteView> update(String peer, String id, RouteUpdate update) {
        try {
            return Optional.ofNullable(rest.patch().uri(peer + "/internal/routes/{id}", id)
                    .contentType(MediaType.APPLICATION_JSON).body(update)
                    .retrieve().body(RouteView.class));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        } catch (HttpClientErrorException e) {
            String detail;
            try {
                ProblemDetail problem = e.getResponseBodyAs(ProblemDetail.class);
                detail = problem != null && problem.getDetail() != null ? problem.getDetail() : e.getStatusText();
            } catch (RuntimeException parseError) {
                detail = e.getStatusText();
            }
            throw new RemoteRejectionException(e.getStatusCode().value(), detail);
        }
    }
}
