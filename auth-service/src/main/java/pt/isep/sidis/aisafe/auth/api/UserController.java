package pt.isep.sidis.aisafe.auth.api;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import pt.isep.sidis.aisafe.auth.api.dto.AuthDtos.CreateUserRequest;
import pt.isep.sidis.aisafe.auth.api.dto.AuthDtos.UpdateStatusRequest;
import pt.isep.sidis.aisafe.auth.api.dto.AuthDtos.UserResponse;
import pt.isep.sidis.aisafe.auth.application.UserManagementService;
import pt.isep.sidis.aisafe.auth.domain.SystemUser;

import java.net.URI;
import java.util.List;

/** Gestão de utilizadores (só ADMIN — ver SecurityConfig). As escritas são replicadas para as outras réplicas. */
@RestController
@RequestMapping("/api/v1/auth/users")
public class UserController {

    private final UserManagementService service;

    public UserController(UserManagementService service) {
        this.service = service;
    }

    @PostMapping
    @Operation(summary = "Criar utilizador", description = "Guarda nesta réplica e propaga às réplicas pares.")
    public ResponseEntity<UserResponse> create(@Valid @RequestBody CreateUserRequest request) {
        SystemUser user = service.create(request.username(), request.password(), request.role());
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{username}").buildAndExpand(user.getUsername().value()).toUri();
        return ResponseEntity.created(location).body(UserResponse.of(user));
    }

    @GetMapping
    @Operation(summary = "Listar utilizadores")
    public List<UserResponse> list() {
        return service.list().stream().map(UserResponse::of).toList();
    }

    @GetMapping("/{username}")
    @Operation(summary = "Obter utilizador")
    public UserResponse get(@PathVariable String username) {
        return UserResponse.of(service.get(username));
    }

    @PatchMapping("/{username}/status")
    @Operation(summary = "Ativar/desativar utilizador", description = "Um utilizador desativado deixa de conseguir fazer login.")
    public UserResponse changeStatus(@PathVariable String username, @Valid @RequestBody UpdateStatusRequest request) {
        return UserResponse.of(service.changeStatus(username, request.enabled()));
    }
}
