package pt.isep.sidis.aisafe.messaging.commands;

import tools.jackson.databind.JsonNode;

/**
 * Resposta da dona a um comando (request-reply), enviada para o {@code reply_to} do pedido.
 *
 * @param commandId   comando a que responde
 * @param state       DONE ou REJECTED
 * @param httpStatus  código HTTP equivalente
 * @param aggregateId agregado criado/alterado
 * @param body        representação do resultado (ex. a vista do agregado)
 * @param message     motivo da recusa
 */
public record CommandReply(String commandId, CommandStatus.State state, int httpStatus, String aggregateId,
                           JsonNode body, String message) {
}
