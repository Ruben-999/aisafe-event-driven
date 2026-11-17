package pt.isep.sidis.aisafe.maintenance.infrastructure.peers;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import pt.isep.sidis.aisafe.maintenance.infrastructure.resilience.CircuitBreaker;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * Pergunta o mesmo a todas as réplicas pares <b>em paralelo</b> (uma thread virtual por par) e junta as respostas.
 *
 * <ul>
 *   <li>Cada par tem um prazo (timeout de ligação + leitura); quem não responder a tempo fica em
 *       {@code unavailable} e o resultado é marcado como parcial — não se fica à espera do mais lento.</li>
 *   <li><b>Retry</b>: uma falha rápida e transitória (ligação recusada/reset, 5xx) é repetida até
 *       {@value #MAX_ATTEMPTS} tentativas com backoff exponencial, só enquanto couber no prazo — a latência máxima
 *       não aumenta. Não se repetem timeouts (par lento ou em baixo) nem 4xx (o par respondeu). Os comandos
 *       reencaminhados à réplica dona ({@link #askAllOnce}) nunca se repetem, para não serem aplicados duas vezes.</li>
 *   <li>Um circuit breaker por par evita estar sempre a esperar pelo timeout de um par que está em baixo; conta uma
 *       falha por pedido, depois de esgotadas as tentativas.</li>
 *   <li>Os pares respondem só com os seus dados locais (API /internal), por isso não há reencaminhamento em
 *       cadeia nem ciclos (r1 → r2 → r1).</li>
 * </ul>
 */
@Component
public class PeerFanOut {

    private static final Logger log = LoggerFactory.getLogger(PeerFanOut.class);
    static final int MAX_ATTEMPTS = 3;
    static final long INITIAL_BACKOFF_MS = 100;

    private final List<String> peers;
    private final CircuitBreaker circuitBreaker;
    private final long deadlineMs;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public PeerFanOut(ReplicaProperties properties, Clock clock) {
        this.peers = properties.peers();
        this.circuitBreaker = new CircuitBreaker(properties.failureThreshold(), properties.openDuration(), clock);
        this.deadlineMs = properties.connectTimeout().plus(properties.readTimeout()).toMillis() + 250;
    }

    public List<String> peers() {
        return peers;
    }

    public Map<String, CircuitBreaker.State> circuitStates() {
        Map<String, CircuitBreaker.State> states = new LinkedHashMap<>();
        peers.forEach(p -> states.put(p, circuitBreaker.state(p)));
        return states;
    }

    /**
     * Leitura em todos os pares (com retry de falhas transitórias). A função deve devolver null quando o par respondeu
     * mas não tem o dado (ex.: 404); só exceções contam como falha do par.
     */
    public <T> PeerResults<T> askAll(String operation, Function<String, T> call) {
        return fanOut(operation, call, MAX_ATTEMPTS);
    }

    /**
     * Comando reencaminhado à réplica dona: <b>uma só tentativa</b>. Um timeout de leitura pode chegar depois de o par
     * já ter aplicado a alteração, e repeti-la aplicá-la-ia duas vezes; quem chamou recebe a falha e decide.
     */
    public <T> PeerResults<T> askAllOnce(String operation, Function<String, T> call) {
        return fanOut(operation, call, 1);
    }

    private <T> PeerResults<T> fanOut(String operation, Function<String, T> call, int maxAttempts) {
        Map<String, CompletableFuture<T>> futures = new LinkedHashMap<>();
        List<String> unavailable = new ArrayList<>();
        String requestId = MDC.get("requestId");
        long deadline = System.currentTimeMillis() + deadlineMs;
        for (String peer : peers) {
            if (!circuitBreaker.allows(peer)) {
                log.debug("{}: skipping {} (circuit open)", operation, peer);
                unavailable.add(peer);
                continue;
            }
            futures.put(peer, CompletableFuture.supplyAsync(() -> {
                if (requestId != null) MDC.put("requestId", requestId);
                try {
                    return callWithRetry(operation, peer, call, deadline, maxAttempts);
                } finally {
                    MDC.remove("requestId");
                }
            }, executor));
        }
        Map<String, T> responses = new LinkedHashMap<>();
        for (var entry : futures.entrySet()) {
            String peer = entry.getKey();
            try {
                long remaining = Math.max(1, deadline - System.currentTimeMillis());
                T value = entry.getValue().get(remaining, TimeUnit.MILLISECONDS);
                circuitBreaker.recordSuccess(peer);
                if (value != null) responses.put(peer, value);
            } catch (Exception e) {
                entry.getValue().cancel(true);
                circuitBreaker.recordFailure(peer);
                unavailable.add(peer);
                Throwable cause = e.getCause() != null ? e.getCause() : e;
                log.warn("{}: peer {} unavailable ({})", operation, peer, cause.toString());
            }
        }
        return new PeerResults<>(responses, unavailable);
    }

    /** Chama o par, repetindo falhas transitórias com backoff exponencial enquanto houver tempo até ao prazo. */
    private <T> T callWithRetry(String operation, String peer, Function<String, T> call, long deadline, int maxAttempts) {
        long backoff = INITIAL_BACKOFF_MS;
        for (int attempt = 1; ; attempt++) {
            try {
                return call.apply(peer);
            } catch (ResourceAccessException | HttpServerErrorException e) {
                boolean fitsDeadline = System.currentTimeMillis() + backoff < deadline;
                if (attempt >= maxAttempts || !fitsDeadline || isTimeout(e) || Thread.currentThread().isInterrupted()) {
                    throw e;
                }
                log.warn("{}: attempt {}/{} to {} failed ({}); retrying in {} ms",
                        operation, attempt, maxAttempts, peer, e.getMessage(), backoff);
                try {
                    Thread.sleep(backoff);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
                backoff *= 2;
            }
        }
    }

    /** Um par que não respondeu a tempo está lento ou em baixo, não teve uma falha transitória: não se repete. */
    private static boolean isTimeout(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof HttpTimeoutException || t instanceof SocketTimeoutException) return true;
        }
        return false;
    }

    /** Respostas dos pares que responderam (só as não nulas) e lista dos que não responderam. */
    public record PeerResults<T>(Map<String, T> responses, List<String> unavailable) {}
}
