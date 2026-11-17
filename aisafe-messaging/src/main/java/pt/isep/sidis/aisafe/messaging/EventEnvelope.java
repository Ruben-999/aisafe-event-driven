package pt.isep.sidis.aisafe.messaging;

import tools.jackson.databind.JsonNode;

import java.time.Instant;

/**
 * Envelope comum de todos os eventos de domínio publicados em {@code aisafe.events} (Desenho §6.2).
 *
 * @param eventId          identificador único (idempotência nos consumidores)
 * @param eventType        tipo, igual à routing key sem o prefixo do agregado, ex. {@code aircraft.status-changed}
 * @param schemaVersion    versão do payload; só se acrescentam campos opcionais, mudança incompatível → nova versão
 * @param aggregateId      identidade do agregado (ex. matrícula)
 * @param aggregateVersion versão do agregado depois da alteração; as projeções ignoram versões ≤ à que já têm
 * @param occurredAt       quando aconteceu (relógio da instância dona)
 * @param producer         instância que publicou, ex. {@code aircraft-r1}
 * @param correlationId    pedido original (X-Request-Id), igual em toda a cadeia de eventos
 * @param causationId      evento ou comando que causou este (null se veio de um pedido HTTP)
 * @param payload          estado do agregado depois da alteração (event-carried state transfer)
 */
public record EventEnvelope(String eventId, String eventType, int schemaVersion, String aggregateId,
                            long aggregateVersion, Instant occurredAt, String producer, String correlationId,
                            String causationId, JsonNode payload) {
}
