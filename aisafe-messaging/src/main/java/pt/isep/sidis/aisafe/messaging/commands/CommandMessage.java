package pt.isep.sidis.aisafe.messaging.commands;

import tools.jackson.databind.JsonNode;

import java.time.Instant;

/**
 * Comando enviado para a instância dona de um agregado ({@code aisafe.commands}, routing key {@code <serviço>.<n>}).
 *
 * @param commandId     identificador único (idempotência e {@code GET /api/v1/commands/{id}})
 * @param commandType   tipo, ex. {@code aircraft.register}
 * @param service       serviço destino
 * @param partitionKey  chave que escolheu a dona (ex. matrícula)
 * @param issuedBy      instância que recebeu o pedido HTTP
 * @param issuedAt      quando foi emitido
 * @param correlationId pedido original (X-Request-Id)
 * @param payload       dados do comando
 */
public record CommandMessage(String commandId, String commandType, String service, String partitionKey,
                             String issuedBy, Instant issuedAt, String correlationId, JsonNode payload) {
}
