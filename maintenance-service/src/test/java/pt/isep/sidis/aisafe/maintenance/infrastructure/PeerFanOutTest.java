package pt.isep.sidis.aisafe.maintenance.infrastructure;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import pt.isep.sidis.aisafe.maintenance.infrastructure.peers.PeerFanOut;
import pt.isep.sidis.aisafe.maintenance.infrastructure.peers.ReplicaProperties;
import pt.isep.sidis.aisafe.maintenance.infrastructure.resilience.CircuitBreaker.State;

import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** Reencaminhamento aos pares: retry só de falhas transitórias, dentro do prazo, e nunca em comandos. */
class PeerFanOutTest {

    private static final String PEER = "http://peer";

    private final PeerFanOut fanOut = new PeerFanOut(new ReplicaProperties("maintenance-test", List.of(PEER), "key",
            Duration.ofMillis(300), Duration.ofMillis(700), null, 3, Duration.ofSeconds(10)), Clock.systemUTC());
    private final AtomicInteger calls = new AtomicInteger();

    @AfterEach
    void reset() {
        calls.set(0);
    }

    @Test
    void transientFailureIsRetriedAndThePeerAnswers() {
        var result = fanOut.askAll("find", p -> {
            if (calls.incrementAndGet() == 1) throw new ResourceAccessException("Connection reset");
            return "data";
        });

        assertThat(result.responses()).containsEntry(PEER, "data");
        assertThat(result.unavailable()).isEmpty();
        assertThat(calls).hasValue(2);
    }

    @Test
    void persistentFailureGivesUpAfterThreeAttemptsAndCountsOneFailure() {
        var result = fanOut.askAll("find", p -> {
            calls.incrementAndGet();
            throw new HttpServerErrorException(HttpStatus.SERVICE_UNAVAILABLE);
        });

        assertThat(result.unavailable()).containsExactly(PEER);
        assertThat(calls).hasValue(3);
        // 1 falha por pedido: o circuito (limiar 3) continua fechado
        assertThat(fanOut.circuitStates()).containsEntry(PEER, State.CLOSED);
    }

    @Test
    void clientErrorsAndNotFoundAreNotRetried() {
        var rejected = fanOut.askAll("find", p -> {
            calls.incrementAndGet();
            throw new HttpClientErrorException(HttpStatus.BAD_REQUEST);
        });
        assertThat(calls).hasValue(1);
        assertThat(rejected.unavailable()).containsExactly(PEER);

        calls.set(0);
        var notFound = fanOut.askAll("find", p -> {
            calls.incrementAndGet();
            return null; // o par respondeu 404
        });
        assertThat(calls).hasValue(1);
        assertThat(notFound.responses()).isEmpty();
        assertThat(notFound.unavailable()).isEmpty();
    }

    @Test
    void commandsForwardedToTheOwnerAreNeverRetried() {
        var result = fanOut.askAllOnce("forward update", p -> {
            calls.incrementAndGet();
            throw new ResourceAccessException("Read timed out");
        });

        assertThat(calls).hasValue(1);
        assertThat(result.unavailable()).containsExactly(PEER);
    }

    @Test
    void timeoutsAreNotRetried() {
        var result = fanOut.askAll("find", p -> {
            calls.incrementAndGet();
            throw new ResourceAccessException("I/O error", new HttpTimeoutException("request timed out"));
        });

        assertThat(calls).hasValue(1); // havia tempo para repetir, mas um par lento não melhora com retry
        assertThat(result.unavailable()).containsExactly(PEER);
    }

    @Test
    void noRetryWhenTheDeadlineIsAlreadySpent() {
        long start = System.currentTimeMillis();
        var result = fanOut.askAll("find", p -> {
            calls.incrementAndGet();
            sleep(1_200); // prazo = 300 + 700 + 250 ms: depois disto já não cabe outra tentativa
            throw new ResourceAccessException("Connection reset");
        });

        assertThat(calls).hasValue(1);
        assertThat(result.unavailable()).containsExactly(PEER);
        assertThat(System.currentTimeMillis() - start).isLessThan(1_600);
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
