package pt.isep.sidis.aisafe.maintenance.infrastructure.tls;

import org.slf4j.MDC;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import pt.isep.sidis.aisafe.maintenance.infrastructure.audit.RequestIdFilter;
import pt.isep.sidis.aisafe.maintenance.infrastructure.peers.ReplicaProperties;
import pt.isep.sidis.aisafe.maintenance.infrastructure.security.ServiceAuthenticationFilter;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;

/**
 * Fábrica dos clientes HTTP usados para falar com réplicas pares e com outros componentes.
 * Centraliza: timeouts curtos, TLS/mTLS (se configurado), chave de serviço e propagação do X-Request-Id
 * (para seguir um pedido nos logs de todas as réplicas por onde passa).
 */
@Component
public class HttpClients {

    private final ReplicaProperties replica;
    private final TlsClientProperties tls;
    private final SSLContext sslContext;

    public HttpClients(ReplicaProperties replica, TlsClientProperties tls) {
        this.replica = replica;
        this.tls = tls;
        this.sslContext = tls.enabled() ? buildSslContext(tls) : null;
    }

    public RestClient restClient(Duration readTimeout) {
        HttpClient.Builder builder = HttpClient.newBuilder().connectTimeout(replica.connectTimeout());
        if (sslContext != null) {
            builder.sslContext(sslContext);
        }
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(builder.build());
        factory.setReadTimeout(readTimeout);
        RestClient.Builder rest = RestClient.builder()
                .requestFactory(factory)
                .requestInterceptor((request, body, execution) -> {
                    String requestId = MDC.get(RequestIdFilter.MDC_KEY);
                    if (requestId != null) {
                        request.getHeaders().set(RequestIdFilter.HEADER, requestId);
                    }
                    return execution.execute(request, body);
                });
        if (replica.serviceKey() != null && !replica.serviceKey().isBlank()) {
            rest.defaultHeader(ServiceAuthenticationFilter.HEADER, replica.serviceKey());
        }
        return rest.build();
    }

    public boolean tlsEnabled() {
        return sslContext != null;
    }

    private static SSLContext buildSslContext(TlsClientProperties tls) {
        try {
            TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tmf.init(load(tls.trustStore(), tls.trustStorePassword()));
            KeyManagerFactory kmf = null;
            if (tls.keyStore() != null && !tls.keyStore().isBlank()) {
                kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
                kmf.init(load(tls.keyStore(), tls.keyStorePassword()), password(tls.keyStorePassword()));
            }
            SSLContext context = SSLContext.getInstance("TLSv1.3");
            context.init(kmf == null ? null : kmf.getKeyManagers(), tmf.getTrustManagers(), null);
            return context;
        } catch (Exception e) {
            throw new IllegalStateException("Could not configure TLS client: " + e.getMessage(), e);
        }
    }

    private static KeyStore load(String location, String password) throws Exception {
        String path = location.startsWith("file:") ? location.substring(5) : location;
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(Path.of(path))) {
            store.load(in, password(password));
        }
        return store;
    }

    private static char[] password(String password) {
        return password == null ? new char[0] : password.toCharArray();
    }
}
