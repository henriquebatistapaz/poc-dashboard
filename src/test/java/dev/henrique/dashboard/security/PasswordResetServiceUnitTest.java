package dev.henrique.dashboard.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.henrique.dashboard.domain.PasswordResetToken;
import dev.henrique.dashboard.domain.UserAccount;
import dev.henrique.dashboard.domain.UserRole;
import dev.henrique.dashboard.repository.AuthAuditRepository;
import dev.henrique.dashboard.repository.PasswordResetAttemptRepository;
import dev.henrique.dashboard.repository.PasswordResetTokenRepository;
import dev.henrique.dashboard.repository.UserAccountRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.server.ResponseStatusException;

/** Contrato do primeiro acesso; espelho dos testes do Worker (cloudflare/test). */
class PasswordResetServiceUnitTest {

    private final UserAccountRepository users = mock(UserAccountRepository.class);
    private final PasswordResetTokenRepository tokens = mock(PasswordResetTokenRepository.class);
    private final PasswordResetAttemptRepository attempts = mock(PasswordResetAttemptRepository.class);
    private final AuthAuditRepository audit = mock(AuthAuditRepository.class);
    private final PasswordResetService service =
            new PasswordResetService(users, tokens, attempts, audit, "https://poc-dashboard.h7.app.br/");

    private UserAccount admin() {
        UserAccount user = new UserAccount("admin@example.com", "hash-antigo", UserRole.ADMIN);
        user.setId(1L);
        return user;
    }

    @Test
    void requestIsGenericAndOnlyCreatesTokenForExistingUser() {
        when(users.findByEmailIgnoreCaseAndEnabledTrue("ninguem@example.com")).thenReturn(Optional.empty());
        service.request("ninguem@example.com", "127.0.0.1");
        service.request("sem-arroba", "127.0.0.1");
        service.request(null, "127.0.0.1");
        verify(tokens, never()).save(any());

        when(users.findByEmailIgnoreCaseAndEnabledTrue("admin@example.com")).thenReturn(Optional.of(admin()));
        when(tokens.findByUserIdAndUsedAtIsNull(1L)).thenReturn(List.of());
        service.request(" Admin@Example.com ", "127.0.0.1");
        ArgumentCaptor<PasswordResetToken> saved = ArgumentCaptor.forClass(PasswordResetToken.class);
        verify(tokens).save(saved.capture());
        assertThat(saved.getValue().getTokenHash()).hasSize(64);
        assertThat(saved.getValue().getExpiresAt()).isAfter(Instant.now());
    }

    @Test
    void requestRateLimitIsSilent() {
        when(attempts.countByEmailAndCreatedAtAfter(any(), any())).thenReturn(3L);
        service.request("admin@example.com", "127.0.0.1");
        verify(tokens, never()).save(any());
        verify(users, never()).findByEmailIgnoreCaseAndEnabledTrue(any());
    }

    @Test
    void createLinkReturnsFragmentUrlAndInvalidatesPrevious() {
        UserAccount user = admin();
        PasswordResetToken previous = new PasswordResetToken(1L, "a".repeat(64),
                Instant.now().minusSeconds(60), Instant.now().plusSeconds(600));
        when(users.findByEmailIgnoreCaseAndEnabledTrue("admin@example.com")).thenReturn(Optional.of(user));
        when(tokens.findByUserIdAndUsedAtIsNull(1L)).thenReturn(List.of(previous));
        var link = service.createLink("admin@example.com");
        assertThat(link.resetUrl()).startsWith("https://poc-dashboard.h7.app.br/definir-senha#token=");
        assertThat(previous.getUsedAt()).isNotNull();
        assertThat(link.toString()).doesNotContain("token=");

        when(users.findByEmailIgnoreCaseAndEnabledTrue("ninguem@example.com")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.createLink("ninguem@example.com"))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("not-found");
    }

    @Test
    void confirmChangesPasswordOnceAndBumpsTokenVersion() {
        UserAccount user = admin();
        String raw = "token-de-teste";
        PasswordResetToken row = new PasswordResetToken(1L, PasswordResetService.sha256Hex(raw),
                Instant.now(), Instant.now().plusSeconds(600));
        when(tokens.findByTokenHash(PasswordResetService.sha256Hex(raw))).thenReturn(Optional.of(row));
        when(users.findById(1L)).thenReturn(Optional.of(user));
        when(tokens.findByUserIdAndUsedAtIsNull(1L)).thenReturn(List.of(row));

        assertThatThrownBy(() -> service.confirm(raw, "curta"))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("weak-password");
        service.confirm(raw, "Nova-Senha-Forte-1");
        assertThat(user.getPasswordHash()).startsWith("$2");
        assertThat(user.getTokenVersion()).isEqualTo(1);
        assertThat(row.getUsedAt()).isNotNull();
    }

    @Test
    void confirmRejectsExpiredUsedAndUnknownTokens() {
        UserAccount user = admin();
        PasswordResetToken expired = new PasswordResetToken(1L, PasswordResetService.sha256Hex("velho"),
                Instant.now().minusSeconds(3600), Instant.now().minusSeconds(60));
        when(tokens.findByTokenHash(PasswordResetService.sha256Hex("velho"))).thenReturn(Optional.of(expired));
        when(users.findById(1L)).thenReturn(Optional.of(user));
        assertThatThrownBy(() -> service.confirm("velho", "Nova-Senha-Forte-1"))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("invalid-or-expired-token");

        when(tokens.findByTokenHash(any())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.confirm("desconhecido", "Nova-Senha-Forte-1"))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("invalid-or-expired-token");
        assertThatThrownBy(() -> service.confirm(null, "Nova-Senha-Forte-1"))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("invalid-or-expired-token");
    }

    @Test
    void strongPasswordPolicyMatchesWorker() {
        assertThat(PasswordResetService.isStrongPassword("Nova-Senha-Forte-1")).isTrue();
        assertThat(PasswordResetService.isStrongPassword("abcdefghijkl")).isFalse();
        assertThat(PasswordResetService.isStrongPassword("curta1")).isFalse();
        assertThat(PasswordResetService.isStrongPassword(null)).isFalse();
    }
}
