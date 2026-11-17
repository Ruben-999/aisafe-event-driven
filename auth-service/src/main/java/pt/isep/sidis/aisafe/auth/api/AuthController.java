package pt.isep.sidis.aisafe.auth.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import pt.isep.sidis.aisafe.auth.api.dto.AuthDtos.LoginRequest;
import pt.isep.sidis.aisafe.auth.api.dto.AuthDtos.LoginResponse;
import pt.isep.sidis.aisafe.auth.application.LoginService;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final LoginService loginService;

    public AuthController(LoginService loginService) {
        this.loginService = loginService;
    }

    @PostMapping("/login")
    @SecurityRequirements // público
    @Operation(summary = "Login", description = "Devolve um JWT com os claims sub (username) e role. Público.")
    public LoginResponse login(@Valid @RequestBody LoginRequest request) {
        LoginService.LoginResult result = loginService.login(request.username(), request.password());
        return new LoginResponse(result.token(), "Bearer", result.username(), result.role(), result.expiresAt());
    }
}
