package dev.henrique.dashboard.security;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import java.nio.charset.StandardCharsets;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import dev.henrique.dashboard.repository.UserAccountRepository;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;

@Configuration
public class JwtConfiguration {
    public static final String ISSUER = "poc-dashboard";

    @Bean
    SecretKey jwtKey(@Value("${dashboard.jwt-secret:}") String configured) {
        byte[] bytes = configured.getBytes(StandardCharsets.UTF_8);
        if (bytes.length == 0) {
            // Login is disabled without configuration; an ephemeral verification key keeps read-only mode usable.
            bytes = new byte[32];
            new java.security.SecureRandom().nextBytes(bytes);
        } else if (bytes.length < 32) {
            throw new IllegalArgumentException("DASHBOARD_JWT_SECRET must contain at least 32 UTF-8 bytes");
        }
        return new SecretKeySpec(bytes, "HmacSHA256");
    }

    @Bean
    JwtEncoder jwtEncoder(SecretKey key) { return new NimbusJwtEncoder(new ImmutableSecret<>(key)); }

    @Bean
    JwtDecoder jwtDecoder(SecretKey key, UserAccountRepository users) {
        var decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        // Troca de senha incrementa token_version: JWT emitido antes (claim tv
        // menor) deixa de valer. Espelho do auth() do Worker (ver PARIDADE.md).
        OAuth2TokenValidator<Jwt> tokenVersion = jwt -> {
            var user = users.findByEmailIgnoreCase(jwt.getSubject() == null ? "" : jwt.getSubject());
            // Usuario removido/desativado: JWT nao vale ate expirar (espelho do Worker).
            if (user.isEmpty()) return OAuth2TokenValidatorResult.failure(
                    new OAuth2Error("invalid_token", "User no longer exists", null));
            Object tv = jwt.getClaim("tv");
            long claimed = tv instanceof Number number ? number.longValue() : 0L;
            return user.get().isEnabled() && claimed == user.get().getTokenVersion()
                    ? OAuth2TokenValidatorResult.success()
                    : OAuth2TokenValidatorResult.failure(
                            new OAuth2Error("invalid_token", "Token superseded by password change", null));
        };
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(ISSUER), tokenVersion));
        return decoder;
    }
}
