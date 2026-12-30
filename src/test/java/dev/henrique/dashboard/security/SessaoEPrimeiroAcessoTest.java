package dev.henrique.dashboard.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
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
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.web.server.ResponseStatusException;

/** Quando a sessão deixa de valer e quando o link de primeiro acesso é recusado. */
class SessaoEPrimeiroAcessoTest {
    private static final String EMAIL = "user@example.org";
    private static final String SENHA = "Senha-Forte-123";

    private final UserAccountRepository users = mock(UserAccountRepository.class);
    private final PasswordResetTokenRepository tokens = mock(PasswordResetTokenRepository.class);
    private final PasswordResetAttemptRepository attempts = mock(PasswordResetAttemptRepository.class);
    private final PasswordResetService service = new PasswordResetService(
            users, tokens, attempts, mock(AuthAuditRepository.class), "http://localhost:8084");

    private final JwtConfiguration jwt = new JwtConfiguration();
    private final javax.crypto.SecretKey key = jwt.jwtKey("integration-test-secret-at-least-32-bytes");
    private final JwtEncoder encoder = jwt.jwtEncoder(key);
    private final JwtDecoder decoder = jwt.jwtDecoder(key, users);

    private static UserAccount user() {
        var user = new UserAccount(EMAIL, "hash", UserRole.OPERATOR);
        user.setId(1L);
        return user;
    }

    private String token(String subject, Integer version) {
        var now = Instant.now();
        var claims = JwtClaimsSet.builder().issuer(JwtConfiguration.ISSUER).issuedAt(now).expiresAt(now.plusSeconds(60));
        if (subject != null) claims.subject(subject);
        if (version != null) claims.claim("tv", version);
        return encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(), claims.build())).getTokenValue();
    }

    @Test
    void tokenDeixaDeValerAposTrocaDeSenhaOuDesativacao() {
        var user = user();
        when(users.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(user));
        String antigo = token(EMAIL, 0);
        assertThat(decoder.decode(antigo).getSubject()).isEqualTo(EMAIL);

        user.changePassword("novo");
        assertThatThrownBy(() -> decoder.decode(antigo)).isInstanceOf(JwtValidationException.class);
        String atual = token(EMAIL, 1);
        assertThat(decoder.decode(atual).getSubject()).isEqualTo(EMAIL);

        user.setEnabled(false);
        assertThatThrownBy(() -> decoder.decode(atual)).isInstanceOf(JwtValidationException.class);
    }

    @Test
    void tokenSemUsuarioNaoVale() {
        when(users.findByEmailIgnoreCase("")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> decoder.decode(token(null, 0))).isInstanceOf(JwtValidationException.class);
        assertThat(SecurityConfiguration.currentAuthorities(null, users)).isEmpty();
    }

    @Test
    void corpoAcimaDoLimiteERecusado() throws Exception {
        var request = new MockHttpServletRequest();
        request.setContent(new byte[16_385]);
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();
        SecurityConfiguration.bodySizeFilter().doFilter(request, response, chain);
        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void limitePorIpEEmailGrandeDemais() {
        when(attempts.countByIpAndCreatedAtAfter(any(), any())).thenReturn(10L);
        service.request("a".repeat(300) + "@example.org", "127.0.0.1");
        verify(attempts, never()).save(any());

        service.request("a@" + "b".repeat(300), "127.0.0.1");
        verify(attempts).save(argThat(attempt -> attempt.getEmail().length() == 254));
        verify(users, never()).findByEmailIgnoreCaseAndEnabledTrue(any());
    }

    @Test
    void linkSemEmailNaoEncontraNinguem() {
        when(users.findByEmailIgnoreCaseAndEnabledTrue("")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.createLink(null)).isInstanceOf(ResponseStatusException.class);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {" "})
    void recusaTokenAusente(String token) {
        assertThatThrownBy(() -> service.confirm(token, SENHA)).hasMessageContaining("invalid-or-expired-token");
    }

    @Test
    void recusaTokenGrandeUsadoExpiradoOuDeUsuarioDesativado() {
        assertThatThrownBy(() -> service.confirm("t".repeat(201), SENHA)).hasMessageContaining("invalid-or-expired-token");

        var now = Instant.now();
        var user = user();
        when(users.findById(1L)).thenReturn(Optional.of(user));
        var usado = new PasswordResetToken(1L, "h", now, now.plusSeconds(60));
        usado.markUsed(now);
        var expirado = new PasswordResetToken(1L, "h", now.minusSeconds(120), now.minusSeconds(60));
        for (var row : new PasswordResetToken[] {usado, expirado}) {
            when(tokens.findByTokenHash(any())).thenReturn(Optional.of(row));
            assertThatThrownBy(() -> service.confirm("t", SENHA)).hasMessageContaining("invalid-or-expired-token");
        }
        when(tokens.findByTokenHash(any())).thenReturn(Optional.of(new PasswordResetToken(1L, "h", now, now.plusSeconds(60))));
        user.setEnabled(false);
        assertThatThrownBy(() -> service.confirm("t", SENHA)).hasMessageContaining("invalid-or-expired-token");
        verify(users, never()).save(any());
    }

    @Test
    void senhaSemMinusculaEAlgoritmoAusente() {
        assertThat(PasswordResetService.isStrongPassword("ABCDEFGHIJ12")).isTrue();
        assertThatThrownBy(() -> PasswordResetService.hashHex("x", "INEXISTENTE")).isInstanceOf(IllegalStateException.class);
    }
}
