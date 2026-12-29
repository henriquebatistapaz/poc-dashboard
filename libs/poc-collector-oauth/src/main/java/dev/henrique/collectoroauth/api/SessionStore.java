package dev.henrique.collectoroauth.api;

import dev.henrique.collectoroauth.MastodonOAuthClient;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Sessões e logins pendentes em memória. Tokens ficam só no servidor; o cliente recebe um id opaco. */
public final class SessionStore {
    private static final Duration PENDING_TTL = Duration.ofMinutes(10);
    static final int MAX_PENDING = 1_000;
    static final int MAX_SESSIONS = 10_000;
    private final Duration sessionTtl;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private final Map<String, PendingLogin> pending = new ConcurrentHashMap<>();

    public SessionStore(Duration sessionTtl) {
        this.sessionTtl = sessionTtl;
    }

    public record Session(String origin, String accessToken, Instant expiresAt) {
        @Override public String toString() {
            return "Session[origin=" + origin + ", accessToken=***, expiresAt=" + expiresAt + "]";
        }
    }

    public record PendingLogin(String origin, MastodonOAuthClient.OAuthApp app, String codeVerifier,
                               Instant expiresAt) {
        @Override public String toString() {
            return "PendingLogin[origin=" + origin + ", app=***, codeVerifier=***, expiresAt=" + expiresAt + "]";
        }
    }

    public String create(String origin, String accessToken) {
        purgeExpiredSessions();
        if (sessions.size() >= MAX_SESSIONS) {
            throw new IllegalStateException("Limite de sessões atingido.");
        }
        String id = randomId();
        sessions.put(id, new Session(origin, accessToken, Instant.now().plus(sessionTtl)));
        return id;
    }

    public Optional<Session> find(String id) {
        if (id == null) return Optional.empty();
        Session session = sessions.get(id);
        if (session == null) return Optional.empty();
        if (Instant.now().isAfter(session.expiresAt())) {
            sessions.remove(id);
            return Optional.empty();
        }
        return Optional.of(session);
    }

    public void remove(String id) {
        if (id != null) sessions.remove(id);
    }

    public void putPending(String state, MastodonOAuthClient.OAuthApp app, String origin,
                           String codeVerifier) {
        Instant now = Instant.now();
        pending.values().removeIf(login -> now.isAfter(login.expiresAt()));
        if (pending.size() >= MAX_PENDING) {
            throw new IllegalStateException("Limite de logins pendentes atingido.");
        }
        pending.put(state, new PendingLogin(origin, app, codeVerifier, now.plus(PENDING_TTL)));
    }

    /**
     * Consome o login pendente: cada state só pode ser usado uma vez.
     * A comparação é em tempo constante sobre todos os states pendentes
     * (mapa limitado a MAX_PENDING), sem atalho por hash/igualdade.
     */
    public Optional<PendingLogin> takePending(String state) {
        if (state == null) return Optional.empty();
        byte[] supplied = state.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String matchedKey = null;
        PendingLogin matched = null;
        for (Map.Entry<String, PendingLogin> entry : pending.entrySet()) {
            boolean equal = java.security.MessageDigest.isEqual(supplied,
                    entry.getKey().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if (equal) {
                matchedKey = entry.getKey();
                matched = entry.getValue();
            }
        }
        if (matched == null) return Optional.empty();
        pending.remove(matchedKey, matched);
        if (Instant.now().isAfter(matched.expiresAt())) return Optional.empty();
        return Optional.of(matched);
    }

    private void purgeExpiredSessions() {
        Instant now = Instant.now();
        sessions.values().removeIf(session -> now.isAfter(session.expiresAt()));
    }

    private String randomId() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
