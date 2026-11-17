package pt.isep.sidis.aisafe.auth.api;

import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.web.bind.annotation.*;
import pt.isep.sidis.aisafe.auth.application.ReplicatedUserState;
import pt.isep.sidis.aisafe.auth.application.UserReplicationService;

import java.util.List;
import java.util.Map;

/**
 * API interna usada apenas entre réplicas do Auth (papel SERVICE: certificado de cliente mTLS, ou chave de
 * serviço em desenvolvimento sem TLS — ver ServiceAuthenticationFilter).
 * Não aparece no Swagger público.
 */
@Hidden
@RestController
@RequestMapping("/internal/users")
public class InternalReplicationController {

    private final UserReplicationService replicationService;

    public InternalReplicationController(UserReplicationService replicationService) {
        this.replicationService = replicationService;
    }

    /** Estado completo desta réplica — usado pela anti-entropia dos pares. */
    @GetMapping
    public List<ReplicatedUserState> all() {
        return replicationService.snapshot();
    }

    /** Recebe o estado de um utilizador vindo de um par e aplica-o (last-writer-wins). */
    @PutMapping("/{username}")
    public Map<String, String> receive(@PathVariable String username, @RequestBody ReplicatedUserState state) {
        if (!username.equalsIgnoreCase(state.username())) {
            throw new IllegalArgumentException("Path username does not match body username.");
        }
        return Map.of("result", replicationService.apply(state).name());
    }
}
