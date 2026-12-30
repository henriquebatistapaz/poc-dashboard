package dev.henrique.dashboard.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;
import dev.henrique.dashboard.domain.UserRole;
import dev.henrique.dashboard.repository.UserAccountRepository;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;

@Configuration
public class SecurityConfiguration {
    @Bean
    SecurityFilterChain security(HttpSecurity http, @Value("${dashboard.api-key:}") String apiKey, JwtDecoder jwtDecoder, UserAccountRepository users) throws Exception {
        var filter = apiKeyFilter(apiKey);
        var jwtConverter = new JwtAuthenticationConverter();
        jwtConverter.setJwtGrantedAuthoritiesConverter(jwt -> currentAuthorities(jwt.getSubject(), users));
        return http.csrf(csrf -> csrf.disable())
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives(
                                "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; font-src 'self' data:; connect-src 'self'; media-src 'self' blob:; worker-src 'self' blob:; object-src 'none'; base-uri 'self'; frame-ancestors 'none'; form-action 'self'"))
                        .frameOptions(frame -> frame.deny())
                        .referrerPolicy(referrer -> referrer.policy(
                                org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                        .permissionsPolicyHeader(permissions -> permissions.policy("camera=(), microphone=(), geolocation=(), payment=(), usb=()"))
                        .addHeaderWriter(new org.springframework.security.web.header.writers.StaticHeadersWriter(
                                "Cross-Origin-Opener-Policy", "same-origin"))
                        .addHeaderWriter(new org.springframework.security.web.header.writers.StaticHeadersWriter(
                                "Cross-Origin-Resource-Policy", "same-origin"))
                        .addHeaderWriter(new org.springframework.security.web.header.writers.StaticHeadersWriter(
                                "X-Robots-Tag", "noindex, nofollow")))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ERROR).permitAll()
                        .requestMatchers("/v1/health").permitAll()
                        // Swagger protegido (POC interna): login ou API key de leitura.
                        .requestMatchers("/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs/**")
                                .hasAnyAuthority("ROLE_API_READER", "SCOPE_items:read")
                        .requestMatchers(HttpMethod.POST, "/v1/auth/login").permitAll()
                        .requestMatchers(HttpMethod.POST, "/v1/auth/password-reset/request", "/v1/auth/password-reset/confirm").permitAll()
                        .requestMatchers(HttpMethod.POST, "/v1/admin/password-reset-link").hasAuthority("SCOPE_admin:users")
                        .requestMatchers("/v1/admin/users/**").hasAuthority("SCOPE_admin:users")
                        .requestMatchers(HttpMethod.POST, "/v1/collections", "/v1/collections/schedules").hasAuthority("SCOPE_collections:write")
                        .requestMatchers(HttpMethod.GET, "/v1/collections", "/v1/collections/**").hasAuthority("SCOPE_collections:write")
                        .requestMatchers(HttpMethod.GET, "/v1/items", "/v1/items/**").hasAnyAuthority("ROLE_API_READER", "SCOPE_items:read")
                        .requestMatchers(HttpMethod.DELETE, "/v1/items/**").hasAuthority("SCOPE_items:delete")
                        .requestMatchers(HttpMethod.GET, "/v1/integrations/mastodon/callback").permitAll()
                        .requestMatchers("/v1/integrations/mastodon/**").hasAuthority("SCOPE_collections:write")
                        .anyRequest().denyAll())
                .oauth2ResourceServer(oauth -> oauth.jwt(jwt -> jwt.decoder(jwtDecoder).jwtAuthenticationConverter(jwtConverter)))
                .exceptionHandling(errors -> errors.authenticationEntryPoint((request, response, error) -> response.sendError(401)))
                .addFilterBefore(filter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(bodySizeFilter(), UsernamePasswordAuthenticationFilter.class)
                .build();
    }

    /** Scope vem do papel ATUAL no banco, nunca do claim do token (Worker idem). */
    static java.util.Collection<GrantedAuthority> currentAuthorities(String subject, UserAccountRepository users) {
        return users.findByEmailIgnoreCase(subject == null ? "" : subject)
                .filter(u -> u.isEnabled())
                .map(u -> (u.getRole() == UserRole.ADMIN
                        ? java.util.List.of("items:read", "items:delete", "collections:write", "admin:users")
                        : java.util.List.of("items:read", "collections:write")).stream()
                        .<GrantedAuthority>map(scope -> new SimpleGrantedAuthority("SCOPE_" + scope))
                        .toList())
                .orElseGet(java.util.List::of);
    }

    /** Teto de corpo 16KB (espelho do readJson do Worker) via Content-Length. */
    static OncePerRequestFilter bodySizeFilter() {
        return new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                            FilterChain chain) throws ServletException, IOException {
                if (request.getContentLengthLong() > 16384) {
                    response.sendError(413);
                    return;
                }
                chain.doFilter(request, response);
            }
        };
    }

    static OncePerRequestFilter apiKeyFilter(String apiKey) {
        byte[] expected = apiKey.getBytes(StandardCharsets.UTF_8);
        return new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                            FilterChain chain) throws ServletException, IOException {
                String supplied = request.getHeader("X-API-Key");
                if (SecurityContextHolder.getContext().getAuthentication() == null && expected.length > 0 && supplied != null
                        && MessageDigest.isEqual(expected, supplied.getBytes(StandardCharsets.UTF_8))) {
                    var context = SecurityContextHolder.createEmptyContext();
                    context.setAuthentication(new UsernamePasswordAuthenticationToken("api-reader", null, java.util.List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_API_READER"))));
                    SecurityContextHolder.setContext(context);
                }
                chain.doFilter(request, response);
            }
        };
    }
}
