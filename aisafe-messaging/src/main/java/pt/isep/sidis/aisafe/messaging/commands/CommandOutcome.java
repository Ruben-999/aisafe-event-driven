package pt.isep.sidis.aisafe.messaging.commands;

import tools.jackson.databind.JsonNode;

/**
 * Resultado de enviar um comando, visto pela instância que recebeu o pedido HTTP:
 * <ul>
 *   <li>{@link Done} — a dona respondeu a tempo e aplicou o comando → 201/200;</li>
 *   <li>{@link Rejected} — a dona respondeu a tempo mas recusou (regra de negócio) → 4xx;</li>
 *   <li>{@link Pending} — a dona não respondeu no prazo (em baixo ou lenta): o comando ficou na fila durável e será
 *       processado quando ela voltar → 202 Accepted com o link para o estado do comando.</li>
 * </ul>
 */
public sealed interface CommandOutcome {

    String commandId();

    record Done(String commandId, int httpStatus, String aggregateId, JsonNode body) implements CommandOutcome {}

    record Rejected(String commandId, int httpStatus, String message) implements CommandOutcome {}

    record Pending(String commandId) implements CommandOutcome {}
}
