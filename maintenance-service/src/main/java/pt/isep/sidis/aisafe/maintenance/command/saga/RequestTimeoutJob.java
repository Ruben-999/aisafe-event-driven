package pt.isep.sidis.aisafe.maintenance.command.saga;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import pt.isep.sidis.aisafe.maintenance.application.RecordCommandService;
import pt.isep.sidis.aisafe.maintenance.command.eventstore.EventStore;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Saga — <b>timeout</b> (Desenho §6.6): um pedido que fica REQUESTED mais do que
 * {@code aisafe.maintenance.saga-timeout} (30 s) é cancelado (compensação), para não ficar pendurado se o Aircraft
 * estiver em baixo. Se o Aircraft processar o pedido mais tarde, recebe também o {@code cancelled} e liberta a
 * aeronave: a Saga converge. Cada instância só vê os seus registos (os da sua partição), por isso não há trabalho
 * duplicado entre instâncias nem é preciso eleger um líder.
 */
@Component
@ConditionalOnCommandSide
public class RequestTimeoutJob implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(RequestTimeoutJob.class);

    private final EventStore store;
    private final RecordCommandService records;
    private final Clock clock;
    private final Duration timeout;
    private ScheduledExecutorService executor;

    public RequestTimeoutJob(EventStore store, RecordCommandService records, Clock clock,
                             @Value("${aisafe.maintenance.saga-timeout:30s}") Duration timeout) {
        this.store = store;
        this.records = records;
        this.clock = clock;
        this.timeout = timeout;
    }

    /** Uma passagem: cancela os pedidos expirados (também chamado nos testes). */
    public int cancelExpired() {
        int cancelled = 0;
        for (String id : store.requestedBefore(clock.instant().minus(timeout))) {
            try {
                records.cancel(id, "No answer from Aircraft within " + timeout.toSeconds() + " s (Saga timeout)");
                cancelled++;
            } catch (RuntimeException e) {
                log.warn("Saga timeout of {} failed, will retry: {}", id, e.toString());
            }
        }
        return cancelled;
    }

    @Override
    public synchronized void start() {
        long period = Math.max(1000, timeout.toMillis() / 3);
        executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "maintenance-saga-timeout");
            t.setDaemon(true);
            return t;
        });
        executor.scheduleWithFixedDelay(this::cancelExpired, period, period, TimeUnit.MILLISECONDS);
    }

    @Override
    public synchronized void stop() {
        if (executor != null) executor.shutdownNow();
        executor = null;
    }

    @Override
    public synchronized boolean isRunning() {
        return executor != null;
    }
}
