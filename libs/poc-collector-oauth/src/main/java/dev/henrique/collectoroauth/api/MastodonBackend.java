package dev.henrique.collectoroauth.api;

import dev.henrique.collectoroauth.MastodonConfig;
import dev.henrique.collectoroauth.MastodonOAuthClient;
import dev.henrique.collectoroauth.MastodonPost;
import dev.henrique.collectoroauth.MastodonSearchService;
import dev.henrique.collectoroauth.MastodonWriteService;
import java.net.URI;
import java.net.http.HttpClient;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Fachada: login OAuth por sessão e operações Mastodon usando o token guardado na sessão. */
public final class MastodonBackend {
    static final String APP_NAME = "poc-collector-oauth";
    private final SessionStore sessions;
    private final String redirectUri;
    private final Map<String, MastodonOAuthClient.OAuthApp> apps = new ConcurrentHashMap<>();
    private final HttpClient http;

    public MastodonBackend(SessionStore sessions, String redirectUri) {
        this(sessions, redirectUri, HttpClient.newBuilder()
                .connectTimeout(java.time.Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build());
    }

    MastodonBackend(SessionStore sessions, String redirectUri, HttpClient http) {
        this.sessions = sessions;
        this.redirectUri = redirectUri;
        this.http = http;
    }

    private MastodonOAuthClient oauth(String origin) {
        return new MastodonOAuthClient(origin, http);
    }

    /** Inicia o login: registra o app na instância (uma vez) e devolve a URL de autorização. */
    public String startLogin(String instanceInput) {
        if (instanceInput == null || instanceInput.isBlank()) {
            throw new IllegalArgumentException("Parâmetro obrigatório: instance");
        }
        String origin = MastodonConfig.originOf(URI.create(instanceInput.trim()));
        MastodonOAuthClient oauth = oauth(origin);
        MastodonOAuthClient.OAuthApp app = apps.get(origin);
        if (app == null) {
            app = oauth.registerApp(APP_NAME, redirectUri);
            apps.put(origin, app);
        }
        MastodonOAuthClient.AuthorizationRequest request = oauth.authorizationRequest(app);
        sessions.putPending(request.state(), app, origin);
        return request.url().toString();
    }

    /** Conclui o login e devolve o id da nova sessão. */
    public String finishLogin(String state, String code) {
        SessionStore.PendingLogin pending = sessions.takePending(state)
                .orElseThrow(() -> new ApiException(400, "Login expirado ou inválido."));
        String token = oauth(pending.origin()).exchangeCode(pending.app(), code);
        return sessions.create(pending.origin(), token);
    }

    public Optional<String> instanceOf(String sessionId) {
        return sessions.find(sessionId).map(SessionStore.Session::origin);
    }

    public void logout(String sessionId) {
        sessions.remove(sessionId);
    }

    public List<MastodonPost> search(String sessionId, String query, int limit) {
        var service = new MastodonSearchService(config(sessionId), http);
        return service.searchPublicStatuses(query, limit);
    }

    public MastodonPost publish(String sessionId, String text, String visibility) {
        return write(sessionId).publish(text, visibility);
    }

    public boolean favourite(String sessionId, String statusId) {
        return write(sessionId).favourite(statusId);
    }

    public void delete(String sessionId, String statusId) {
        write(sessionId).delete(statusId);
    }

    private MastodonWriteService write(String sessionId) {
        return new MastodonWriteService(config(sessionId), http);
    }

    private MastodonConfig config(String sessionId) {
        SessionStore.Session session = sessions.find(sessionId)
                .orElseThrow(() -> new ApiException(401, "Sessão ausente ou expirada. Faça login de novo."));
        return new MastodonConfig(URI.create(session.origin()), session.accessToken());
    }
}
