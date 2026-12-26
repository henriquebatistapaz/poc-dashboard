package dev.henrique.dashboard.security;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import dev.henrique.dashboard.domain.UserAccount;
import dev.henrique.dashboard.domain.UserRole;
import dev.henrique.dashboard.repository.UserAccountRepository;
import jakarta.servlet.FilterChain;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtEncoder;

/** Cobertura 100%: login sem @ e filtro de API key. */
class CoberturaSecurityTest {
    @AfterEach
    void limpar() { SecurityContextHolder.clearContext(); }

    @Test
    void loginSemArrobaUsaDominioLocal() {
        JwtEncoder encoder = mock(JwtEncoder.class);
        UserAccountRepository users = mock(UserAccountRepository.class);
        UserManagementService passwords = mock(UserManagementService.class);
        when(users.existsByEnabledTrue()).thenReturn(true);
        var admin = new UserAccount("admin@localhost.test", "hash", UserRole.ADMIN);
        when(users.findByEmailIgnoreCaseAndEnabledTrue("admin@localhost.test"))
                .thenReturn(Optional.of(admin));
        when(passwords.matches("senha", "hash")).thenReturn(true);
        Jwt jwt = mock(Jwt.class);
        when(jwt.getTokenValue()).thenReturn("token");
        when(encoder.encode(any())).thenReturn(jwt);
        var service = new AdminLoginService(
                "segredo-com-mais-de-32-bytes-para-teste", encoder, users, passwords);
        assertEquals("token", service.login("admin", "senha").accessToken());
    }

    @Test
    void filtroApiKeyBranches() throws Exception {
        FilterChain chain = mock(FilterChain.class);
        // autenticação já presente: não troca
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("alguem", null, List.of()));
        var req1 = new MockHttpServletRequest();
        req1.addHeader("X-API-Key", "chave");
        SecurityConfiguration.apiKeyFilter("chave")
                .doFilter(req1, new MockHttpServletResponse(), chain);
        assertEquals("alguem", SecurityContextHolder.getContext().getAuthentication().getName());
        SecurityContextHolder.clearContext();
        // chave configurada vazia
        var req2 = new MockHttpServletRequest();
        req2.addHeader("X-API-Key", "chave");
        SecurityConfiguration.apiKeyFilter("")
                .doFilter(req2, new MockHttpServletResponse(), chain);
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        // sem header
        SecurityConfiguration.apiKeyFilter("chave")
                .doFilter(new MockHttpServletRequest(), new MockHttpServletResponse(), chain);
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        // header errado
        var req4 = new MockHttpServletRequest();
        req4.addHeader("X-API-Key", "errada");
        SecurityConfiguration.apiKeyFilter("chave")
                .doFilter(req4, new MockHttpServletResponse(), chain);
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        // header certo
        var req5 = new MockHttpServletRequest();
        req5.addHeader("X-API-Key", "chave");
        SecurityConfiguration.apiKeyFilter("chave")
                .doFilter(req5, new MockHttpServletResponse(), chain);
        assertEquals("api-reader", SecurityContextHolder.getContext().getAuthentication().getName());
        verify(chain, times(5)).doFilter(any(), any());
    }
}
