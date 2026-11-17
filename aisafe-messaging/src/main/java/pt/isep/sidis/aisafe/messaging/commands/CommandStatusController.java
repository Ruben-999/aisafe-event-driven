package pt.isep.sidis.aisafe.messaging.commands;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /api/v1/commands/{commandId}} — estado de um comando aceite com 202 (PENDING, DONE ou REJECTED).
 * O serviço tem de autorizar este caminho na sua {@code SecurityConfig}.
 */
@RestController
public class CommandStatusController {

    private final CommandStatusStore store;

    public CommandStatusController(CommandStatusStore store) {
        this.store = store;
    }

    @GetMapping("/api/v1/commands/{commandId}")
    public ResponseEntity<?> status(@PathVariable String commandId) {
        return store.find(commandId)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND).body(ProblemDetail.forStatusAndDetail(
                        HttpStatus.NOT_FOUND, "Unknown command " + commandId + " (never seen here, or expired).")));
    }
}
