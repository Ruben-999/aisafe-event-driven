package pt.isep.sidis.aisafe.messaging.outbox;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.function.Supplier;

/**
 * Inbox / consumidor idempotente (Desenho §6.3): o identificador da mensagem é gravado na mesma transação em que o
 * efeito é aplicado. Como a outbox garante "pelo menos uma vez", a mesma mensagem pode chegar duas vezes; com a
 * inbox o efeito acontece <b>exatamente uma vez</b>.
 *
 * <p>Usar para efeitos que não são idempotentes por si (passos de uma Saga, comandos). As projeções e as cópias de
 * referência já são idempotentes pela {@code aggregateVersion} e não precisam disto.</p>
 */
public class Inbox {

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public Inbox(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Executa {@code effect} se a mensagem ainda não foi processada por este consumidor; senão não faz nada. */
    @Transactional(propagation = Propagation.REQUIRED)
    public boolean runOnce(String messageId, String consumer, Runnable effect) {
        return runOnceAndGet(messageId, consumer, () -> {
            effect.run();
            return Boolean.TRUE;
        }) != null;
    }

    /** Versão que devolve o resultado do efeito, ou {@code null} se a mensagem já tinha sido processada. */
    @Transactional(propagation = Propagation.REQUIRED)
    public <T> T runOnceAndGet(String messageId, String consumer, Supplier<T> effect) {
        if (alreadyProcessed(messageId, consumer)) {
            return null;
        }
        jdbc.update("INSERT INTO aisafe_inbox (message_id, consumer, processed_at) VALUES (?, ?, ?)",
                messageId, consumer, Timestamp.from(clock.instant()));
        return effect.get();
    }

    public boolean alreadyProcessed(String messageId, String consumer) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM aisafe_inbox WHERE message_id = ? AND consumer = ?",
                Integer.class, messageId, consumer);
        return n != null && n > 0;
    }
}
