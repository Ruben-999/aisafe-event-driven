package pt.isep.sidis.aisafe.maintenance.api;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import pt.isep.sidis.aisafe.messaging.commands.CommandOutcome;
import pt.isep.sidis.aisafe.messaging.commands.CommandRejectedException;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.util.Map;
import java.util.function.Function;

/**
 * Converte o resultado de um comando (Desenho §5.3) numa resposta HTTP:
 * <ul>
 *   <li>{@code Done} → 201/200 com a representação devolvida pela dona;</li>
 *   <li>{@code Rejected} → o código da recusa (via {@code GlobalExceptionHandler});</li>
 *   <li>{@code Pending} → 202 Accepted + {@code Location} do estado do comando: a dona não respondeu a tempo, o
 *       comando ficou na fila durável dela e será aplicado quando voltar.</li>
 * </ul>
 * Cabeçalhos: {@code X-Command-Id} e {@code X-Command-Owner} (instância dona que executou/vai executar).
 */
final class CommandResponses {

    private CommandResponses() {}

    record Rendered(Object body, URI location, String etag) {}

    static ResponseEntity<?> toResponse(CommandOutcome outcome, String ownerInstance, Function<JsonNode, Rendered> render) {
        return switch (outcome) {
            case CommandOutcome.Done done -> {
                Rendered r = render.apply(done.body());
                var builder = ResponseEntity.status(done.httpStatus())
                        .header(ReplicaHeaders.COMMAND_ID, done.commandId())
                        .header(ReplicaHeaders.COMMAND_OWNER, ownerInstance)
                        .header(ReplicaHeaders.SERVED_BY, ownerInstance);
                if (done.httpStatus() == HttpStatus.CREATED.value() && r.location() != null) {
                    builder.location(r.location());
                }
                if (r.etag() != null) {
                    builder.eTag(r.etag());
                }
                yield builder.body(r.body());
            }
            case CommandOutcome.Rejected rejected -> throw new CommandRejectedException(rejected.httpStatus(), rejected.message());
            case CommandOutcome.Pending pending -> ResponseEntity.accepted()
                    .location(URI.create("/api/v1/commands/" + pending.commandId()))
                    .header(ReplicaHeaders.COMMAND_ID, pending.commandId())
                    .header(ReplicaHeaders.COMMAND_OWNER, ownerInstance)
                    .body(Map.of("commandId", pending.commandId(), "state", "PENDING",
                            "detail", "The owner instance (" + ownerInstance + ") did not answer in time; the command "
                                    + "is queued and will be applied when it is back.",
                            "status", "/api/v1/commands/" + pending.commandId()));
        };
    }
}
