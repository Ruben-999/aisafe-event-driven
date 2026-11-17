package pt.isep.sidis.aisafe.aircraft.infrastructure.peers;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;
import pt.isep.sidis.aisafe.aircraft.application.AircraftModelState;
import pt.isep.sidis.aisafe.aircraft.application.AircraftView;
import pt.isep.sidis.aisafe.aircraft.application.RemoteRejectionException;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftSearchCriteria;
import pt.isep.sidis.aisafe.aircraft.infrastructure.tls.HttpClients;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Cliente HTTP para a API interna (/internal/**) das réplicas pares do Aircraft. Toda a comunicação entre
 * réplicas passa por REST — nunca pela BD de outra réplica. Os pares respondem só com dados locais.
 */
@Component
public class PeerClient {

    private static final ParameterizedTypeReference<List<AircraftView>> AIRCRAFT_LIST = new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<List<AircraftModelState>> MODEL_LIST = new ParameterizedTypeReference<>() {};

    private final RestClient rest;

    public PeerClient(HttpClients httpClients, ReplicaProperties properties) {
        this.rest = httpClients.restClient(properties.readTimeout());
    }

    /** Aeronave guardada no shard do par; vazio se o par respondeu 404. */
    public Optional<AircraftView> findAircraft(String peer, String registration) {
        try {
            return Optional.ofNullable(rest.get().uri(peer + "/internal/aircrafts/{reg}", registration)
                    .retrieve().body(AircraftView.class));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }

    public List<AircraftView> searchAircraft(String peer, AircraftSearchCriteria c) {
        URI uri = UriComponentsBuilder.fromUriString(peer + "/internal/aircrafts")
                .queryParamIfPresent("model", Optional.ofNullable(c.modelName()))
                .queryParamIfPresent("status", Optional.ofNullable(c.status()).map(Enum::name))
                .queryParamIfPresent("year", Optional.ofNullable(c.year()))
                .encode().build().toUri();
        List<AircraftView> result = rest.get().uri(uri).retrieve().body(AIRCRAFT_LIST);
        return result == null ? List.of() : result;
    }

    /**
     * Reencaminha uma alteração de estado para o par. Vazio se o par não tem a aeronave (404); se o par a tem
     * mas recusa (400 validação, 409 versão desatualizada), a recusa é devolvida tal e qual ao cliente.
     */
    public Optional<AircraftView> changeStatus(String peer, String registration, String status, Long version) {
        try {
            return Optional.ofNullable(rest.patch().uri(peer + "/internal/aircrafts/{reg}/status", registration)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("status", status == null ? "" : status, "version", version == null ? -1 : version))
                    .retrieve().body(AircraftView.class));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        } catch (HttpClientErrorException e) {
            throw rejection(e.getStatusCode(), e);
        }
    }

    public Optional<AircraftModelState> findModel(String peer, String modelName) {
        try {
            return Optional.ofNullable(rest.get().uri(peer + "/internal/aircraft-models/{name}", modelName)
                    .retrieve().body(AircraftModelState.class));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }

    public List<AircraftModelState> fetchModels(String peer) {
        List<AircraftModelState> result = rest.get().uri(peer + "/internal/aircraft-models").retrieve().body(MODEL_LIST);
        return result == null ? List.of() : result;
    }

    public void pushModel(String peer, AircraftModelState state) {
        rest.put().uri(peer + "/internal/aircraft-models/{name}", state.modelName())
                .contentType(MediaType.APPLICATION_JSON)
                .body(state)
                .retrieve()
                .toBodilessEntity();
    }

    private static RemoteRejectionException rejection(HttpStatusCode status, HttpClientErrorException e) {
        String detail;
        try {
            ProblemDetail problem = e.getResponseBodyAs(ProblemDetail.class);
            detail = problem != null && problem.getDetail() != null ? problem.getDetail() : e.getStatusText();
        } catch (RuntimeException parseError) {
            detail = e.getStatusText();
        }
        return new RemoteRejectionException(status.value(), detail);
    }
}
