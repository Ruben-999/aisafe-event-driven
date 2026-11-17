package pt.isep.sidis.aisafe.maintenance.infrastructure.resilience;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Circuit breaker simples, um por destino (URL de uma réplica).
 *
 * <ul>
 *   <li><b>CLOSED</b> — pedidos passam; cada falha conta, um sucesso repõe o contador.</li>
 *   <li><b>OPEN</b> — após {@code failureThreshold} falhas seguidas, o destino deixa de ser contactado durante
 *       {@code openDuration}: falha logo, sem esperar pelo timeout (evita falhas em cascata e não sobrecarrega
 *       quem está a recuperar).</li>
 *   <li><b>HALF_OPEN</b> — terminado esse tempo, deixa passar um pedido de teste: se correr bem fecha, se
 *       falhar volta a abrir.</li>
 * </ul>
 * Implementação própria (poucas linhas) em vez de Resilience4j para ser fácil de explicar na defesa.
 */
public class CircuitBreaker {

    public enum State { CLOSED, OPEN, HALF_OPEN }

    private final int failureThreshold;
    private final Duration openDuration;
    private final Clock clock;
    private final Map<String, Entry> entries = new ConcurrentHashMap<>();

    public CircuitBreaker(int failureThreshold, Duration openDuration, Clock clock) {
        this.failureThreshold = failureThreshold;
        this.openDuration = openDuration;
        this.clock = clock;
    }

    /** true se o destino pode ser contactado agora. */
    public boolean allows(String target) {
        Entry e = entries.computeIfAbsent(target, t -> new Entry());
        synchronized (e) {
            if (e.state == State.OPEN && !clock.instant().isBefore(e.openUntil)) {
                e.state = State.HALF_OPEN;
                e.trialInFlight = false;
            }
            if (e.state == State.HALF_OPEN) {
                if (e.trialInFlight) return false;
                e.trialInFlight = true;
                return true;
            }
            return e.state == State.CLOSED;
        }
    }

    public void recordSuccess(String target) {
        Entry e = entries.computeIfAbsent(target, t -> new Entry());
        synchronized (e) {
            e.state = State.CLOSED;
            e.consecutiveFailures = 0;
            e.trialInFlight = false;
        }
    }

    public void recordFailure(String target) {
        Entry e = entries.computeIfAbsent(target, t -> new Entry());
        synchronized (e) {
            e.consecutiveFailures++;
            if (e.state == State.HALF_OPEN || e.consecutiveFailures >= failureThreshold) {
                e.state = State.OPEN;
                e.openUntil = clock.instant().plus(openDuration);
                e.trialInFlight = false;
            }
        }
    }

    public State state(String target) {
        Entry e = entries.get(target);
        if (e == null) return State.CLOSED;
        synchronized (e) {
            if (e.state == State.OPEN && !clock.instant().isBefore(e.openUntil)) return State.HALF_OPEN;
            return e.state;
        }
    }

    public Map<String, State> snapshot() {
        Map<String, State> result = new java.util.TreeMap<>();
        entries.keySet().forEach(k -> result.put(k, state(k)));
        return result;
    }

    private static final class Entry {
        State state = State.CLOSED;
        int consecutiveFailures;
        Instant openUntil = Instant.EPOCH;
        boolean trialInFlight;
    }
}
