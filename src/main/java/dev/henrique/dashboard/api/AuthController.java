package dev.henrique.dashboard.api;

import dev.henrique.dashboard.security.AdminLoginService;
import dev.henrique.dashboard.security.PasswordResetService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Authentication", description = "Endpoints for user authentication and JWT generation")
@RestController
@RequestMapping("/v1/auth")
@RequiredArgsConstructor
public class AuthController {
    private final AdminLoginService login;
    private final PasswordResetService passwordReset;

    @Operation(summary = "Authenticate with email and password", description = "Authenticates an administrator or operator and issues a JWT token")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Authentication successful",
                     content = @Content(schema = @Schema(implementation = AdminLoginService.LoginResponse.class))),
        @ApiResponse(responseCode = "400", description = "Invalid request payload"),
        @ApiResponse(responseCode = "401", description = "Invalid credentials or account disabled")
    })
    @PostMapping("/login")
    public AdminLoginService.LoginResponse login(@Valid @RequestBody LoginRequest request) {
        return login.login(request.email(), request.password());
    }

    @Operation(summary = "Request a password reset link",
            description = "Always answers generically, without revealing whether the account exists")
    @PostMapping("/password-reset/request")
    public ResponseEntity<Map<String, String>> requestPasswordReset(
            @RequestBody(required = false) PasswordResetRequest request, HttpServletRequest http) {
        passwordReset.request(request == null ? null : request.email(), http.getRemoteAddr());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(Map.of(
                "status", "accepted",
                "message", "If an account exists for this email, a password reset link will be sent."));
    }

    @Operation(summary = "Set a new password with a reset token")
    @PostMapping("/password-reset/confirm")
    public Map<String, String> confirmPasswordReset(@RequestBody PasswordResetConfirmRequest request) {
        passwordReset.confirm(request.token(), request.newPassword());
        return Map.of("status", "password-updated");
    }

    public record PasswordResetRequest(String email) {
        @Override public String toString() { return "PasswordResetRequest[REDACTED]"; }
    }

    public record PasswordResetConfirmRequest(String token, String newPassword) {
        @Override public String toString() { return "PasswordResetConfirmRequest[REDACTED]"; }
    }

    public record LoginRequest(
        @NotBlank(message = "Email is required")
        @Schema(description = "User email address", example = "admin@example.com")
        String email,

        @NotBlank(message = "Password is required")
        @Schema(description = "Account password", example = "secret")
        String password
    ) {
        @Override public String toString() { return "LoginRequest[REDACTED]"; }
    }
}
