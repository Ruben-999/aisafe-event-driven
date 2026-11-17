package pt.isep.sidis.aisafe.airports.infrastructure;

import org.junit.jupiter.api.Test;
import pt.isep.sidis.aisafe.airports.infrastructure.resilience.CircuitBreaker;
import pt.isep.sidis.aisafe.airports.infrastructure.resilience.CircuitBreaker.State;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class CircuitBreakerTest {

    /** Relógio controlado pelo teste. */
    private static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-10-01T10:00:00Z");
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    private final MutableClock clock = new MutableClock();
    private final CircuitBreaker breaker = new CircuitBreaker(3, Duration.ofSeconds(10), clock);
    private static final String PEER = "http://peer";

    @Test
    void opensAfterConsecutiveFailures() {
        breaker.recordFailure(PEER);
        breaker.recordFailure(PEER);
        assertThat(breaker.allows(PEER)).isTrue();
        breaker.recordFailure(PEER);
        assertThat(breaker.state(PEER)).isEqualTo(State.OPEN);
        assertThat(breaker.allows(PEER)).isFalse();
    }

    @Test
    void aSuccessResetsTheFailureCount() {
        breaker.recordFailure(PEER);
        breaker.recordFailure(PEER);
        breaker.recordSuccess(PEER);
        breaker.recordFailure(PEER);
        assertThat(breaker.state(PEER)).isEqualTo(State.CLOSED);
    }

    @Test
    void halfOpenAllowsOneTrialAndClosesOnSuccess() {
        for (int i = 0; i < 3; i++) breaker.recordFailure(PEER);
        clock.now = clock.now.plusSeconds(11);
        assertThat(breaker.allows(PEER)).isTrue();   // pedido de teste
        assertThat(breaker.allows(PEER)).isFalse();  // só um de cada vez
        breaker.recordSuccess(PEER);
        assertThat(breaker.state(PEER)).isEqualTo(State.CLOSED);
        assertThat(breaker.allows(PEER)).isTrue();
    }

    @Test
    void halfOpenReopensOnFailure() {
        for (int i = 0; i < 3; i++) breaker.recordFailure(PEER);
        clock.now = clock.now.plusSeconds(11);
        assertThat(breaker.allows(PEER)).isTrue();
        breaker.recordFailure(PEER);
        assertThat(breaker.state(PEER)).isEqualTo(State.OPEN);
        assertThat(breaker.allows(PEER)).isFalse();
    }
}
