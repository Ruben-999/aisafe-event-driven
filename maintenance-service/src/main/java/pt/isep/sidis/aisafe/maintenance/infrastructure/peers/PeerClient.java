package pt.isep.sidis.aisafe.maintenance.infrastructure.peers;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;
import pt.isep.sidis.aisafe.maintenance.application.CommandResult;
import pt.isep.sidis.aisafe.maintenance.application.RecordCommand;
import pt.isep.sidis.aisafe.maintenance.application.RecordView;
import pt.isep.sidis.aisafe.maintenance.application.RemoteRejectionException;
import pt.isep.sidis.aisafe.maintenance.application.TemplateState;
import pt.isep.sidis.aisafe.maintenance.domain.RecordSearchCriteria;
import pt.isep.sidis.aisafe.maintenance.infrastructure.tls.HttpClients;

import java.net.URI;
import java.util.List;
import java.util.Optional;

/**
 * Cliente HTTP para a API interna (/internal/**) das réplicas pares do Maintenance: registos (só os do shard do par,
 * nunca reencaminhados → sem ciclos), comandos executados na réplica dona e replicação dos templates.
 */
@Component
public class PeerClient {

    private static final ParameterizedTypeReference<List<RecordView>> RECORDS = new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<List<TemplateState>> TEMPLATES = new ParameterizedTypeReference<>() {};

    private final RestClient rest;

    public PeerClient(HttpClients httpClients, ReplicaProperties properties) {
        this.rest = httpClients.restClient(properties.readTimeout());
    }

    /** Registo guardado no shard do par; vazio se o par respondeu 404. */
    public Optional<RecordView> findRecord(String peer, String id) {
        try {
            return Optional.ofNullable(rest.get().uri(peer + "/internal/maintenance-records/{id}", id)
                    .retrieve().body(RecordView.class));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }

    public List<RecordView> search(String peer, RecordSearchCriteria c) {
        URI uri = UriComponentsBuilder.fromUriString(peer + "/internal/maintenance-records")
                .queryParamIfPresent("aircraft", Optional.ofNullable(c.aircraft()))
                .queryParamIfPresent("component", Optional.ofNullable(c.component()).map(Enum::name))
                .queryParamIfPresent("status", Optional.ofNullable(c.status()).map(Enum::name))
                .queryParamIfPresent("from", Optional.ofNullable(c.from()))
                .queryParamIfPresent("to", Optional.ofNullable(c.to()))
                .encode().build().toUri();
        List<RecordView> result = rest.get().uri(uri).retrieve().body(RECORDS);
        return result == null ? List.of() : result;
    }

    /**
     * Executa um comando na réplica par. Vazio se o par não tem o registo (404). Se o tem mas recusa (4xx) ou a Saga
     * lá falhou e foi compensada (503), a resposta é devolvida ao cliente original sem alteração.
     */
    public Optional<CommandResult> execute(String peer, String id, RecordCommand command) {
        try {
            return Optional.ofNullable(rest.post().uri(peer + "/internal/maintenance-records/{id}/commands", id)
                    .contentType(MediaType.APPLICATION_JSON).body(command)
                    .retrieve().body(CommandResult.class));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        } catch (HttpClientErrorException e) {
            throw rejection(e.getStatusCode(), e);
        } catch (HttpServerErrorException.ServiceUnavailable e) {
            // O par é o dono e respondeu: a Saga falhou lá (ex.: Aircraft em baixo) e foi compensada.
            throw rejection(e.getStatusCode(), e);
        }
    }

    public List<TemplateState> fetchTemplates(String peer) {
        List<TemplateState> result = rest.get().uri(peer + "/internal/maintenance-templates").retrieve().body(TEMPLATES);
        return result == null ? List.of() : result;
    }

    public void pushTemplate(String peer, TemplateState state) {
        rest.put().uri(peer + "/internal/maintenance-templates/{id}", state.id())
                .contentType(MediaType.APPLICATION_JSON).body(state)
                .retrieve().toBodilessEntity();
    }

    private static RemoteRejectionException rejection(HttpStatusCode status, RestClientResponseException e) {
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
