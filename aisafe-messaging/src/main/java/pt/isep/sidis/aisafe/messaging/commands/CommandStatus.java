package pt.isep.sidis.aisafe.messaging.commands;

import java.time.Instant;

/**
 * Estado de um comando, devolvido por {@code GET /api/v1/commands/{id}} (Desenho §5.3).
 *
 * @param commandId   identificador
 * @param commandType tipo
 * @param state       PENDING (em fila), DONE (aplicado) ou REJECTED (recusado pelas regras de negócio)
 * @param httpStatus  código HTTP equivalente ao resultado (201, 200, 409, 422, ...); null enquanto PENDING
 * @param aggregateId agregado criado/alterado (para construir o link), se houver
 * @param message     motivo da recusa
 * @param updatedAt   última alteração
 */
public record CommandStatus(String commandId, String commandType, State state, Integer httpStatus, String aggregateId,
                            String message, Instant updatedAt) {

    public enum State { PENDING, DONE, REJECTED }

    public static CommandStatus pending(String commandId, String commandType, Instant now) {
        return new CommandStatus(commandId, commandType, State.PENDING, null, null, null, now);
    }
}
