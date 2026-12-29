package dev.henrique.dashboard.api;

import dev.henrique.dashboard.security.PasswordResetService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Link de primeiro acesso gerado por admin autenticado; entrega fora da API (e-mail). */
@Tag(name = "User Administration", description = "Endpoints for user management (ADMIN only)")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequestMapping("/v1/admin")
public class PasswordResetAdminController {
    private final PasswordResetService passwordReset;

    public PasswordResetAdminController(PasswordResetService passwordReset) {
        this.passwordReset = passwordReset;
    }

    @Operation(summary = "Generate a first-access password link (admin only)")
    @PostMapping("/password-reset-link")
    public ResponseEntity<PasswordResetService.ResetLink> createLink(
            @RequestBody AuthController.PasswordResetRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(passwordReset.createLink(request.email()));
    }
}
