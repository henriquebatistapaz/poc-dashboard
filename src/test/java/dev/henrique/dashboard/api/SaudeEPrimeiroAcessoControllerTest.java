package dev.henrique.dashboard.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.henrique.dashboard.security.AdminLoginService;
import dev.henrique.dashboard.security.PasswordResetService;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;

class SaudeEPrimeiroAcessoControllerTest {
    private final PasswordResetService passwordReset = mock(PasswordResetService.class);
    private final AuthController auth = new AuthController(mock(AdminLoginService.class), passwordReset);

    @Test
    void saudeRespondeConformeOBanco() {
        var jdbc = mock(JdbcTemplate.class);
        var controller = new HealthController(jdbc);
        assertThat(controller.health().getStatusCode()).isEqualTo(HttpStatus.OK);
        when(jdbc.queryForObject("SELECT 1", Integer.class)).thenThrow(new DataAccessResourceFailureException("fora"));
        var fora = controller.health();
        assertThat(fora.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(fora.getBody()).containsOnly(java.util.Map.entry("status", "error"));
    }

    @Test
    void pedidoDeSenhaRespondeSempreIgual() {
        var http = new MockHttpServletRequest();
        var comEmail = auth.requestPasswordReset(new AuthController.PasswordResetRequest("a@example.org"), http);
        var semCorpo = auth.requestPasswordReset(null, http);
        assertThat(comEmail.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(semCorpo.getBody()).isEqualTo(comEmail.getBody());
        verify(passwordReset).request("a@example.org", "127.0.0.1");
        verify(passwordReset).request(null, "127.0.0.1");
    }

    @Test
    void confirmacaoELinkNaoMostramSegredos() {
        var confirm = new AuthController.PasswordResetConfirmRequest("segredo", "nova-senha");
        assertThat(auth.confirmPasswordReset(confirm)).containsEntry("status", "password-updated");
        verify(passwordReset).confirm("segredo", "nova-senha");
        assertThat(confirm.toString()).doesNotContain("segredo", "nova-senha");

        var request = new AuthController.PasswordResetRequest("a@example.org");
        assertThat(request.toString()).doesNotContain("example.org");
        var link = new PasswordResetService.ResetLink("https://example.org/#token=x", Instant.EPOCH);
        when(passwordReset.createLink("a@example.org")).thenReturn(link);
        var response = new PasswordResetAdminController(passwordReset).createLink(request);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isEqualTo(link);
    }
}
