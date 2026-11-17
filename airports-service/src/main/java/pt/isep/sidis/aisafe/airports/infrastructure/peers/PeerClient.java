package pt.isep.sidis.aisafe.airports.infrastructure.peers;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;
import pt.isep.sidis.aisafe.airports.application.AirportCommand;
import pt.isep.sidis.aisafe.airports.application.AirportView;
import pt.isep.sidis.aisafe.airports.application.RemoteRejectionException;
import pt.isep.sidis.aisafe.airports.domain.AirportSearchCriteria;
import pt.isep.sidis.aisafe.airports.infrastructure.tls.HttpClients;

import java.net.URI;
import java.util.List;
import java.util.Optional;

/**
 * Cliente HTTP para a API interna (/internal/**) das réplicas pares do Airports. Os pares respondem só com os
 * dados do seu shard e nunca reencaminham (sem ciclos).
 */
@Component
public class PeerClient {

    private static final ParameterizedTypeReference<List<AirportView>> AIRPORT_LIST = new ParameterizedTypeReference<>() {};

    private final RestClient rest;

    public PeerClient(HttpClients httpClients, ReplicaProperties properties) {
        this.rest = httpClients.restClient(properties.readTimeout());
    }

    public Optional<AirportView> findAirport(String peer, String iata) {
        try {
            return Optional.ofNullable(rest.get().uri(peer + "/internal/airports/{iata}", iata)
                    .retrieve().body(AirportView.class));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }

    public List<AirportView> searchAirports(String peer, AirportSearchCriteria c) {
        URI uri = UriComponentsBuilder.fromUriString(peer + "/internal/airports")
                .queryParamIfPresent("name", Optional.ofNullable(c.name()))
                .queryParamIfPresent("city", Optional.ofNullable(c.city()))
                .queryParamIfPresent("country", Optional.ofNullable(c.country()))
                .encode().build().toUri();
        List<AirportView> result = rest.get().uri(uri).retrieve().body(AIRPORT_LIST);
        return result == null ? List.of() : result;
    }

    /**
     * Reencaminha um comando para o par. Vazio se o par não tem o aeroporto (404); se o tem mas recusa
     * (400, 409, 422), a recusa é devolvida ao cliente sem alteração.
     */
    public Optional<AirportView> execute(String peer, String iata, AirportCommand command) {
        try {
            return Optional.ofNullable(rest.post().uri(peer + "/internal/airports/{iata}/commands", iata)
                    .contentType(MediaType.APPLICATION_JSON).body(command)
                    .retrieve().body(AirportView.class));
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
