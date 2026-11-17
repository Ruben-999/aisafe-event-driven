package pt.isep.sidis.aisafe.maintenance.infrastructure.remote;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import pt.isep.sidis.aisafe.maintenance.application.DependencyUnavailableException;
import pt.isep.sidis.aisafe.maintenance.application.RemoteRejectionException;
import pt.isep.sidis.aisafe.maintenance.infrastructure.resilience.CircuitBreaker;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;

/**
 * Chama um componente que tem várias réplicas, sem load balancer central (que seria um SPOF):
 * <ol>
 *   <li><b>round robin</b> — cada pedido começa numa réplica diferente, para distribuir a carga;</li>
 *   <li><b>failover</b> — se a réplica falhar (ligação recusada, timeout, 5xx), tenta a seguinte;</li>
 *   <li><b>circuit breaker</b> — réplicas que falham repetidamente são saltadas durante algum tempo.</li>
 * </ol>
 * Um 4xx não é falha da réplica (é o pedido que está errado): é devolvido logo, sem tentar outras.
 */
public class ReplicatedComponentClient {

    private static final Logger log = LoggerFactory.getLogger(ReplicatedComponentClient.class);

    private final String component;
    private final List<String> replicas;
    private final RestClient rest;
    private final CircuitBreaker circuitBreaker;
    private final AtomicInteger next = new AtomicInteger();

    public ReplicatedComponentClient(String component, List<String> replicas, RestClient rest, CircuitBreaker circuitBreaker) {
        this.component = component;
        this.replicas = replicas;
        this.rest = rest;
        this.circuitBreaker = circuitBreaker;
    }

    public <T> T call(String operation, BiFunction<RestClient, String, T> request) {
        if (replicas.isEmpty()) {
            throw new DependencyUnavailableException(component, "no replicas configured");
        }
        int start = Math.floorMod(next.getAndIncrement(), replicas.size());
        for (int i = 0; i < replicas.size(); i++) {
            String replica = replicas.get((start + i) % replicas.size());
            if (!circuitBreaker.allows(replica)) {
                log.debug("{} {}: skipping {} (circuit open)", component, operation, replica);
                continue;
            }
            try {
                T result = request.apply(rest, replica);
                circuitBreaker.recordSuccess(replica);
                return result;
            } catch (HttpClientErrorException e) {
                circuitBreaker.recordSuccess(replica); // a réplica respondeu: está viva
                throw new RemoteRejectionException(e.getStatusCode().value(),
                        component + " rejected " + operation + ": " + e.getStatusText());
            } catch (RuntimeException e) {
                circuitBreaker.recordFailure(replica);
                log.warn("{} {}: replica {} failed ({}), trying next", component, operation, replica, e.toString());
            }
        }
        throw new DependencyUnavailableException(component, "all " + replicas.size() + " replicas failed or are unavailable");
    }
}
