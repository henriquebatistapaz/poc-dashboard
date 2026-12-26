package dev.henrique.collectoroauth.api;

import static org.junit.jupiter.api.Assertions.*;

import dev.henrique.collectoroauth.FakeHttp;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Cobertura 100% da API: rotas/erros/config/sessão não exercitados antes. */
class CoberturaApiTest {
    private static final String FRONTEND = "http://localhost:5173";

    private ApiServer api(FakeHttp fake, boolean secure) {
        ApiConfig config = new ApiConfig(0, FRONTEND + "/", "http://127.0.0.1:0/api/oauth/callback",
                secure, Duration.ofHours(1));
        return new ApiServer(config, new MastodonBackend(new SessionStore(Duration.ofHours(1)),
                config.redirectUri(), fake), true);
    }

    private static FakeHttp mastodon() {
        return new FakeHttp(request -> {
            String key = request.method() + " " + request.uri().getPath();
            String json = switch (key) {
                case "POST /api/v1/apps" -> "{\"client_id\":\"cid\",\"client_secret\":\"csec\"}";
                case "POST /oauth/token" -> "{\"access_token\":\"tok\"}";
                case "GET /api/v2/search" -> "{\"statuses\":[{\"id\":\"1\",\"visibility\":\"public\","
                        + "\"url\":\"https://x/1\",\"content\":\"oi\",\"created_at\":\"2026-11-05T00:00:00Z\"}]}";
                case "POST /api/v1/statuses" -> "{\"id\":\"7\",\"url\":\"https://x/7\",\"content\":\"oi\"}";
                case "POST /api/v1/statuses/7/favourite" -> "{\"favourited\":true}";
                case "DELETE /api/v1/statuses/7" -> "{}";
                default -> "{}";
            };
            int status = key.startsWith("GET /api/v2/search")
                    && request.uri().getQuery().contains("boom") ? 500 : 200;
            return new FakeHttp.Reply(status, json.getBytes(StandardCharsets.UTF_8), Map.of());
        });
    }

    private FakeExchange call(ApiServer api, String method, String path) throws Exception {
        return call(api, method, path, null, null, null, FRONTEND, null);
    }

    private FakeExchange call(ApiServer api, String method, String path, String cookie, String csrf,
                              String body, String origin, String contentType) throws Exception {
        var exchange = new FakeExchange(method, path, body);
        if (origin != null) exchange.header("Origin", origin);
        if (cookie != null) exchange.header("Cookie", cookie);
        if (csrf != null) exchange.header("X-Requested-With", csrf);
        if (contentType != null) exchange.header("Content-Type", contentType);
        api.handle(exchange);
        return exchange;
    }

    private String login(ApiServer api) throws Exception {
        var login = call(api, "GET", "/api/oauth/login?instance=http://127.0.0.1:9");
        assertEquals(200, login.status);
        String url = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(login.bodyText()).path("authorizationUrl").asText();
        String state = url.substring(url.indexOf("state=") + 6);
        var callback = call(api, "GET", "/api/oauth/callback?code=abc&state=" + state);
        assertEquals(302, callback.status);
        String setCookie = callback.getResponseHeaders().getFirst("Set-Cookie");
        return setCookie.substring("poc_sid=".length(), setCookie.indexOf(';'));
    }

    @Test
    void routesAndErrors() throws Exception {
        var api = api(mastodon(), true);
        // OPTIONS + CORS permitido/negado/sem origin
        var options = call(api, "OPTIONS", "/api/health");
        assertEquals(204, options.status);
        assertEquals(FRONTEND, options.getResponseHeaders().getFirst("Access-Control-Allow-Origin"));
        var corsNegado = call(api, "GET", "/api/health", null, null, null, "http://evil.example", null);
        assertNull(corsNegado.getResponseHeaders().getFirst("Access-Control-Allow-Origin"));
        var semOrigin = call(api, "GET", "/api/health", null, null, null, null, null);
        assertEquals(200, semOrigin.status);
        // rotas desconhecidas e métodos errados
        assertEquals(404, call(api, "GET", "/api/nope").status);
        assertEquals(404, call(api, "POST", "/api/health").status);
        assertEquals(404, call(api, "GET", "/api/statuses/7").status);
        assertEquals(404, call(api, "GET", "/api/statuses/7/favourite").status);
        assertEquals(404, call(api, "DELETE", "/api/statuses/7/extra").status);
        assertEquals(404, call(api, "POST", "/api/statuses/7/like").status);
        assertEquals(404, call(api, "POST", "/api/oauth/login").status);
        assertEquals(404, call(api, "POST", "/api/oauth/callback").status);
        assertEquals(404, call(api, "POST", "/api/session").status);
        assertEquals(404, call(api, "GET", "/api/session/logout").status);
        assertEquals(404, call(api, "POST", "/api/search").status);
        assertEquals(404, call(api, "GET", "/api/statuses").status);
        // login sem instance, callback com erro/sem state/sem code, state inválido
        assertEquals(400, call(api, "GET", "/api/oauth/login").status);
        assertEquals(400, call(api, "GET", "/api/oauth/login?instance=").status);
        assertEquals(400, call(api, "GET", "/api/oauth/callback?error=access_denied").status);
        assertEquals(400, call(api, "GET", "/api/oauth/callback?code=abc").status);
        assertEquals(400, call(api, "GET", "/api/oauth/callback?state=x").status);
        assertEquals(400, call(api, "GET", "/api/oauth/callback?state=x&code=abc").status);
        // sessão ausente/inválida
        assertEquals(401, call(api, "GET", "/api/search?q=x").status);
        assertEquals(401, call(api, "GET", "/api/search?q=x", "outro=1", null, null, FRONTEND, null).status);
        assertEquals(401, call(api, "GET", "/api/search?q=x", "poc_sid=inexistente", null, null,
                FRONTEND, null).status);
        var sessaoInvalida = call(api, "GET", "/api/session", "poc_sid=inexistente", null, null, FRONTEND, null);
        assertTrue(sessaoInvalida.bodyText().contains("\"authenticated\":false"));
        // logout sem csrf e com cookie composto
        assertEquals(403, call(api, "POST", "/api/session/logout", null, null, null, FRONTEND, null).status);
        assertEquals(403, call(api, "POST", "/api/session/logout", null, " ", null, FRONTEND, null).status);

        String sid = login(api);
        String cookie = "tema=dark; poc_sid=" + sid + "; outro=1";
        // busca com limit válido/inválido, sem q, erro upstream 502
        assertEquals(200, call(api, "GET", "/api/search?q=x&limit=5", cookie, null, null, FRONTEND, null).status);
        assertEquals(400, call(api, "GET", "/api/search?q=x&limit=abc", cookie, null, null, FRONTEND, null).status);
        assertEquals(400, call(api, "GET", "/api/search", cookie, null, null, FRONTEND, null).status);
        assertEquals(502, call(api, "GET", "/api/search?q=boom", cookie, null, null, FRONTEND, null).status);
        // publish: content-type, corpo inválido/grande, campos não-textuais
        assertEquals(415, call(api, "POST", "/api/statuses", cookie, "1", "{}", FRONTEND, null).status);
        assertEquals(415, call(api, "POST", "/api/statuses", cookie, "1", "{}", FRONTEND, "text/plain").status);
        assertEquals(400, call(api, "POST", "/api/statuses", cookie, "1", "oops", FRONTEND,
                "application/json").status);
        assertEquals(400, call(api, "POST", "/api/statuses", cookie, "1", "[]", FRONTEND,
                "application/json; charset=utf-8").status);
        assertEquals(400, call(api, "POST", "/api/statuses", cookie, "1", "", FRONTEND,
                "application/json").status);
        assertEquals(413, call(api, "POST", "/api/statuses", cookie, "1",
                "{\"text\":\"" + "x".repeat(17000) + "\"}", FRONTEND, "application/json").status);
        assertEquals(400, call(api, "POST", "/api/statuses", cookie, "1", "{\"text\":42}", FRONTEND,
                "application/json").status);
        assertEquals(201, call(api, "POST", "/api/statuses", cookie, "1",
                "{\"text\":\"oi\",\"visibility\":42}", FRONTEND, "application/json").status);
        assertEquals(201, call(api, "POST", "/api/statuses", cookie, "1",
                "{\"text\":\"oi\",\"visibility\":\"private\"}", FRONTEND, "application/json").status);
        assertEquals(400, call(api, "POST", "/api/statuses", cookie, "1",
                "{\"visibility\":\"private\"}", FRONTEND, "application/json").status);
        // favourite/delete sem csrf/sessão
        assertEquals(403, call(api, "POST", "/api/statuses/7/favourite", cookie, null, null, FRONTEND, null).status);
        assertEquals(401, call(api, "POST", "/api/statuses/7/favourite", null, "1", null, FRONTEND, null).status);
        assertEquals(401, call(api, "DELETE", "/api/statuses/7", null, "1", null, FRONTEND, null).status);
        // segundo login reutiliza app registrado; cookie Secure
        String sid2 = login(api);
        assertNotEquals(sid, sid2);
        // logout ok
        assertEquals(204, call(api, "POST", "/api/session/logout", cookie, "1", null, FRONTEND, null).status);
        api.close();
    }

    @Test
    void internalErrorAndSocketLifecycle() throws Exception {
        // backend com http que explode RuntimeException -> 500
        var api = api(new FakeHttp(req -> { throw new IllegalStateException("boom"); }), false);
        assertEquals(500, call(api, "GET", "/api/oauth/login?instance=http://127.0.0.1:9").status);
        api.close();
        // socket real bind/start/port/close
        ApiConfig config = new ApiConfig(0, FRONTEND + "/", "http://127.0.0.1:0/cb", false, Duration.ofHours(1));
        try (var server = new ApiServer(config,
                new MastodonBackend(new SessionStore(Duration.ofHours(1)), config.redirectUri()))) {
            server.start();
            assertTrue(server.port() > 0);
        }
    }

    @Test
    void backendWithoutInjectedHttpAndValidation() {
        var sessions = new SessionStore(Duration.ofHours(1));
        var backend = new MastodonBackend(sessions, "http://127.0.0.1:0/cb");
        assertThrows(IllegalArgumentException.class, () -> backend.startLogin(null));
        assertThrows(IllegalArgumentException.class, () -> backend.startLogin(" "));
        assertThrows(ApiException.class, () -> backend.finishLogin("x", "code"));
        assertTrue(backend.instanceOf(null).isEmpty());
        assertTrue(backend.instanceOf("inexistente").isEmpty());
        backend.logout(null);
        assertThrows(ApiException.class, () -> backend.search("inexistente", "x", 20));
        assertThrows(ApiException.class, () -> backend.publish("inexistente", "oi", null));
        assertThrows(ApiException.class, () -> backend.favourite("inexistente", "7"));
        assertThrows(ApiException.class, () -> backend.delete("inexistente", "7"));
        // sessão válida mas sem http injetado: constrói serviços reais (busca falha de rede ou token)
        String sid = sessions.create("http://127.0.0.1:9", "tok");
        assertEquals("http://127.0.0.1:9", backend.instanceOf(sid).orElseThrow());
        assertThrows(RuntimeException.class, () -> backend.search(sid, "x", 20));
        assertThrows(RuntimeException.class, () -> backend.publish(sid, "oi", null));
        backend.logout(sid);
        assertTrue(backend.instanceOf(sid).isEmpty());
    }

    @Test
    void sessionStoreBranches() throws Exception {
        var store = new SessionStore(Duration.ofMillis(30));
        String id = store.create("https://m.social", "tok");
        assertTrue(store.find(id).isPresent());
        assertTrue(store.find(id).orElseThrow().toString().contains("accessToken=***"));
        assertTrue(store.find(null).isEmpty());
        assertTrue(store.find("inexistente").isEmpty());
        Thread.sleep(60);
        assertTrue(store.find(id).isEmpty());
        store.remove(null);
        String id2 = store.create("https://m.social", "tok");
        store.remove(id2);
        assertTrue(store.find(id2).isEmpty());
        var app = new dev.henrique.collectoroauth.MastodonOAuthClient.OAuthApp("id", "sec", "https://a/cb");
        store.putPending("state1", app, "https://m.social");
        assertTrue(store.takePending("state1").isPresent());
        assertTrue(store.takePending("state1").isEmpty());
        assertTrue(store.takePending(null).isEmpty());
        assertTrue(store.takePending("inexistente").isEmpty());
        var storeCurto = new SessionStore(Duration.ofHours(1), Duration.ofMillis(30));
        storeCurto.putPending("state2", app, "https://m.social");
        Thread.sleep(60);
        assertTrue(storeCurto.takePending("state2").isEmpty());
    }

    @Test
    void apiConfigBranches() {
        assertThrows(IllegalArgumentException.class,
                () -> new ApiConfig(-1, FRONTEND + "/", "https://a/cb", false, Duration.ofHours(1)));
        assertThrows(IllegalArgumentException.class,
                () -> new ApiConfig(65536, FRONTEND + "/", "https://a/cb", false, Duration.ofHours(1)));
        assertThrows(IllegalArgumentException.class,
                () -> new ApiConfig(0, "/sem-host", "https://a/cb", false, Duration.ofHours(1)));
        assertThrows(IllegalArgumentException.class,
                () -> new ApiConfig(0, FRONTEND + "/", "https://a/cb", false, null));
        assertThrows(IllegalArgumentException.class,
                () -> new ApiConfig(0, FRONTEND + "/", "https://a/cb", false, Duration.ZERO));
        assertThrows(IllegalArgumentException.class,
                () -> new ApiConfig(0, FRONTEND + "/", "https://a/cb", false, Duration.ofSeconds(-1)));
        var padrao = ApiConfig.fromEnvironment(Map.of());
        assertEquals(8080, padrao.port());
        assertEquals("http://localhost:5173", padrao.frontendOrigin());
        assertFalse(padrao.secureCookies());
        var custom = ApiConfig.fromEnvironment(Map.of(
                "PORT", "9000", "FRONTEND_URL", "https://app.example.com/",
                "OAUTH_REDIRECT_URI", "https://app.example.com/cb", "COOKIE_SECURE", "true"));
        assertEquals(9000, custom.port());
        assertEquals("https://app.example.com", custom.frontendOrigin());
        assertTrue(custom.secureCookies());
        assertEquals("https://app.example.com/cb", custom.redirectUri());
        var semPorta = new ApiConfig(0, "https://app.example.com/", "https://a/cb", false, Duration.ofHours(1));
        assertEquals("https://app.example.com", semPorta.frontendOrigin());
        // params
        assertTrue(ApiServer.params(null).isEmpty());
        assertTrue(ApiServer.params("").isEmpty());
        assertEquals(Map.of("a", "1", "b", "", "c", "x y"), ApiServer.params("a=1&b&c=x+y&a=2"));
        // ApiException
        var ex = new ApiException(418, "chá");
        assertEquals(418, ex.status());
        assertEquals("chá", ex.getMessage());
    }
}
