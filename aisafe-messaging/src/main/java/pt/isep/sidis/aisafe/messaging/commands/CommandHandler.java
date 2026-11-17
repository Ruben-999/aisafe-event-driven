package pt.isep.sidis.aisafe.messaging.commands;

/**
 * Trata um tipo de comando na instância dona. Basta declarar um bean (no lado de escrita): a biblioteca entrega-lhe
 * os comandos desse tipo, numa transação que inclui a inbox (idempotência) e a publicação de
 * {@code <serviço>.command.completed}. Os eventos de domínio publicados com o {@code EventPublisher} dentro do
 * {@link #handle} ficam na mesma transação.
 *
 * <p>Para recusar um comando, lançar uma exceção: o {@link CommandErrorMapper} traduz para o código HTTP.</p>
 *
 * @param <T> tipo do payload
 */
public interface CommandHandler<T> {

    /** Tipo de comando tratado, ex. {@code aircraft.register}. */
    String commandType();

    Class<T> payloadType();

    CommandResult handle(T payload, CommandMessage command);

    /**
     * @param httpStatus  201 (criado) ou 200 (alterado)
     * @param aggregateId agregado afetado
     * @param body        representação a devolver ao cliente (serializada em JSON)
     */
    record CommandResult(int httpStatus, String aggregateId, Object body) {

        public static CommandResult created(String aggregateId, Object body) {
            return new CommandResult(201, aggregateId, body);
        }

        public static CommandResult ok(String aggregateId, Object body) {
            return new CommandResult(200, aggregateId, body);
        }
    }
}
