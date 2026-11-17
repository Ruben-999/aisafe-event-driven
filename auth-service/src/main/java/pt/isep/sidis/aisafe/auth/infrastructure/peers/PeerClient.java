package pt.isep.sidis.aisafe.auth.infrastructure.peers;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import pt.isep.sidis.aisafe.auth.application.ReplicatedUserState;
import pt.isep.sidis.aisafe.auth.infrastructure.tls.HttpClients;

import java.util.List;

/**
 * Cliente HTTP para as réplicas pares (endpoints /internal/**). Toda a comunicação entre réplicas passa
 * pela API REST — nunca por acesso direto à BD de outra réplica. Com TLS ligado, a ligação é mTLS: esta réplica
 * apresenta o seu certificado (CN=aisafe-auth-rX) e só confia em pares assinados pela CA do projeto.
 * Timeouts curtos para que um par em baixo não bloqueie esta réplica.
 */
@Component
public class PeerClient {

    private static final ParameterizedTypeReference<List<ReplicatedUserState>> USER_LIST = new ParameterizedTypeReference<>() {};

    private final RestClient restClient;

    public PeerClient(HttpClients httpClients, ReplicaProperties properties) {
        this.restClient = httpClients.restClient(properties.readTimeout());
    }

    public void pushUser(String peerBaseUrl, ReplicatedUserState state) {
        restClient.put()
                .uri(peerBaseUrl + "/internal/users/{username}", state.username())
                .contentType(MediaType.APPLICATION_JSON)
                .body(state)
                .retrieve()
                .toBodilessEntity();
    }

    public List<ReplicatedUserState> fetchAllUsers(String peerBaseUrl) {
        List<ReplicatedUserState> users = restClient.get()
                .uri(peerBaseUrl + "/internal/users")
                .retrieve()
                .body(USER_LIST);
        return users == null ? List.of() : users;
    }
}
