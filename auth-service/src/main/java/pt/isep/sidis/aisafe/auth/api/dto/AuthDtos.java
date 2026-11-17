package pt.isep.sidis.aisafe.auth.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import pt.isep.sidis.aisafe.auth.domain.Role;
import pt.isep.sidis.aisafe.auth.domain.SystemUser;

import java.time.Instant;

/** DTOs da API pública do Auth. A entidade nunca é exposta diretamente (nem o hash da password). */
public final class AuthDtos {

    private AuthDtos() {}

    public record LoginRequest(@NotBlank String username, @NotBlank String password) {}

    public record LoginResponse(String token, String tokenType, String username, String role, Instant expiresAt) {}

    public record CreateUserRequest(
            @NotBlank String username,
            @NotBlank @Size(min = 6, max = 100, message = "password must have between 6 and 100 characters") String password,
            @NotNull Role role) {}

    public record UpdateStatusRequest(@NotNull Boolean enabled) {}

    public record UserResponse(String username, Role role, boolean enabled, Instant updatedAt, String lastModifiedBy) {
        public static UserResponse of(SystemUser user) {
            return new UserResponse(user.getUsername().value(), user.getRole(), user.isEnabled(),
                    user.getUpdatedAt(), user.getOriginReplica());
        }
    }
}
