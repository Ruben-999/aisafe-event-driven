package pt.isep.sidis.aisafe.messaging.outbox;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;

/**
 * Transactional Outbox (Desenho §6.3): a mensagem é gravada na tabela {@code aisafe_outbox} <b>na mesma transação</b>
 * que a alteração do agregado. Se a transação falhar, a mensagem não existe; se a instância cair depois do commit,
 * o {@link OutboxRelay} publica-a quando voltar. Garantia: pelo menos uma vez.
 *
 * <p>As linhas não se apagam depois de publicadas: servem de registo dos eventos da dona, para reconstruir
 * projeções (Desenho §5.5).</p>
 */
public class Outbox {

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public Outbox(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public record Entry(long seq, String messageId, String exchange, String routingKey, String type, String body,
                        String traceparent) {
        public Entry(long seq, String messageId, String exchange, String routingKey, String type, String body) {
            this(seq, messageId, exchange, routingKey, type, body, null);
        }
    }

    /** Grava a mensagem. Tem de correr dentro da transação que altera o agregado. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(String messageId, String exchange, String routingKey, String type, String aggregateId, String body) {
        append(messageId, exchange, routingKey, type, aggregateId, body, null);
    }

    /** Grava a mensagem juntamente com o contexto W3C {@code traceparent} atual, para manter o trace contínuo no relay. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(String messageId, String exchange, String routingKey, String type, String aggregateId,
                       String body, String traceparent) {
        jdbc.update("""
                INSERT INTO aisafe_outbox (message_id, exchange_name, routing_key, message_type, aggregate_id, body, traceparent, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)""",
                messageId, exchange, routingKey, type, aggregateId, body, traceparent, Timestamp.from(clock.instant()));
    }

    /** Mensagens ainda por publicar, pela ordem em que foram gravadas. */
    public List<Entry> pending(int limit) {
        return jdbc.query("""
                SELECT seq, message_id, exchange_name, routing_key, message_type, body, traceparent FROM aisafe_outbox
                WHERE published_at IS NULL ORDER BY seq FETCH FIRST ? ROWS ONLY""",
                (rs, i) -> new Entry(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getString(7)), limit);
    }

    public void markPublished(long seq) {
        jdbc.update("UPDATE aisafe_outbox SET published_at = ? WHERE seq = ?", Timestamp.from(clock.instant()), seq);
    }

    /** Todas as mensagens de eventos gravadas por esta instância (para reconstruir projeções noutra instância). */
    public List<Entry> history(String exchange) {
        return jdbc.query("""
                SELECT seq, message_id, exchange_name, routing_key, message_type, body, traceparent FROM aisafe_outbox
                WHERE exchange_name = ? ORDER BY seq""",
                (rs, i) -> new Entry(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getString(7)), exchange);
    }

    public long countPending() {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM aisafe_outbox WHERE published_at IS NULL", Long.class);
        return n == null ? 0 : n;
    }
}
