package dev.henrique.dashboard.security;

import dev.henrique.dashboard.domain.AuthAudit;
import dev.henrique.dashboard.domain.PasswordResetAttempt;
import dev.henrique.dashboard.domain.PasswordResetToken;
import dev.henrique.dashboard.domain.UserAccount;
import dev.henrique.dashboard.repository.AuthAuditRepository;
import dev.henrique.dashboard.repository.PasswordResetAttemptRepository;
import dev.henrique.dashboard.repository.PasswordResetTokenRepository;
import dev.henrique.dashboard.repository.UserAccountRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Primeiro acesso / redefinicao de senha. Espelho do Worker
 * (cloudflare/src/worker.mjs, handlePasswordReset) — mesmo contrato, ver PARIDADE.md.
 * Token aleatorio forte, so o hash SHA-256 gravado, 30 min, uso unico; pedir um
 * novo invalida os anteriores. O pedido publico responde sempre generico e
 * nunca devolve o token: quem entrega o link e o canal do admin (e-mail).
 */
@Service
public class PasswordResetService {
    static final Duration TTL = Duration.ofMinutes(30);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final UserAccountRepository users;
    private final PasswordResetTokenRepository tokens;
    private final PasswordResetAttemptRepository attempts;
    private final AuthAuditRepository audit;
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder();
    private final String publicUrl;

    public PasswordResetService(UserAccountRepository users, PasswordResetTokenRepository tokens,
                                PasswordResetAttemptRepository attempts, AuthAuditRepository audit,
                                @Value("${dashboard.public-url:http://localhost:8084}") String publicUrl) {
        this.users = users;
        this.tokens = tokens;
        this.attempts = attempts;
        this.audit = audit;
        this.publicUrl = publicUrl.replaceAll("/+$", "");
    }

    /** Resposta sempre generica; rate limit silencioso (so nao gera token novo). */
    @Transactional
    public void request(String submittedEmail, String ip) {
        String email = submittedEmail == null ? "" : submittedEmail.trim().toLowerCase();
        if (email.length() > 254) email = email.substring(0, 254);
        if (!email.contains("@")) return;
        Instant since = Instant.now().minus(Duration.ofHours(1));
        long byEmail = attempts.countByEmailAndCreatedAtAfter(email, since);
        long byIp = attempts.countByIpAndCreatedAtAfter(ip, since);
        attempts.save(new PasswordResetAttempt(email, ip, Instant.now()));
        if (byEmail >= 3 || byIp >= 10) return;
        users.findByEmailIgnoreCaseAndEnabledTrue(email).ifPresent(this::createToken);
    }

    /** Interno/autenticado (admin): gera o link p/ entrega pelo canal do admin. */
    @Transactional
    public ResetLink createLink(String submittedEmail) {
        String email = submittedEmail == null ? "" : submittedEmail.trim();
        UserAccount user = users.findByEmailIgnoreCaseAndEnabledTrue(email)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "not-found"));
        Created created = createToken(user);
        // Token no fragmento (#): nunca chega ao servidor, log ou referrer.
        return new ResetLink(publicUrl + "/definir-senha#token=" + created.token(), created.expiresAt());
    }

    @Transactional
    public void confirm(String token, String newPassword) {
        if (!isStrongPassword(newPassword)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "weak-password");
        }
        if (token == null || token.isBlank() || token.length() > 200) throw invalid();
        PasswordResetToken row = tokens.findByTokenHash(sha256Hex(token)).orElseThrow(this::invalid);
        Instant now = Instant.now();
        UserAccount user = users.findById(row.getUserId()).orElseThrow(this::invalid);
        if (row.getUsedAt() != null || !row.getExpiresAt().isAfter(now) || !user.isEnabled()) throw invalid();
        user.changePassword(passwords.encode(newPassword));
        users.save(user);
        for (PasswordResetToken pending : tokens.findByUserIdAndUsedAtIsNull(user.getId())) {
            pending.markUsed(now);
            tokens.save(pending);
        }
        audit.save(new AuthAudit("password-reset.confirmed", user.getEmail(), now));
    }

    static boolean isStrongPassword(String password) {
        if (password == null) return false;
        int bytes = password.getBytes(StandardCharsets.UTF_8).length;
        if (bytes < 12 || bytes > 72) return false;
        int classes = 0;
        if (password.chars().anyMatch(Character::isLowerCase)) classes++;
        if (password.chars().anyMatch(Character::isUpperCase)) classes++;
        if (password.chars().anyMatch(Character::isDigit)) classes++;
        if (password.chars().anyMatch(c -> !Character.isLetterOrDigit(c))) classes++;
        return classes >= 2;
    }

    private Created createToken(UserAccount user) {
        Instant now = Instant.now();
        for (PasswordResetToken pending : tokens.findByUserIdAndUsedAtIsNull(user.getId())) {
            pending.markUsed(now);
            tokens.save(pending);
        }
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        Instant expiresAt = now.plus(TTL);
        tokens.save(new PasswordResetToken(user.getId(), sha256Hex(token), now, expiresAt));
        audit.save(new AuthAudit("password-reset.requested", user.getEmail(), now));
        return new Created(token, expiresAt);
    }

    private ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid-or-expired-token");
    }

    static String sha256Hex(String text) {
        return hashHex(text, "SHA-256");
    }

    // Seam de teste: algoritmo ausente na JVM.
    static String hashHex(String text, String algorithm) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance(algorithm).digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private record Created(String token, Instant expiresAt) { }

    public record ResetLink(String resetUrl, Instant expiresAt) {
        @Override public String toString() { return "ResetLink[REDACTED]"; }
    }
}
