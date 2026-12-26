package dev.henrique.collectoroauth.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.henrique.collectoroauth.FakeHttp;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Sem TCP: handler via FakeExchange e Mastodon falso via FakeHttp. */
class ApiServerTest {
    private static final String FRONTEND = "http://localhost:5173";
    private static final String GOOD_TOKEN = "Bearer tok-abc";
    private final ObjectMapper mapper = new ObjectMapper();
    private ApiServer api;
    private final String instance = "http://127.0.0.1:9";

    record Resp(int status, String body, FakeExchange exchange) {
        java.util.Optional<String> header(String name) {
            return java.util.Optional.ofNullable(exchange.getResponseHeaders().getFirst(name));
        }
    }

    @BeforeEach
    void start() {
        FakeHttp fakeMastodon = new FakeHttp(request -> {
            String key = request.method() + " " + request.uri().getPath();
            String auth = request.headers().firstValue("Authorization").orElse(null);
            String json;
            int status = 200;
            switch (key) {
                case "POST /api/v1/apps" -> json = "{\"client_id\":\"cid\",\"client_secret\":\"csec\"}";
                case "POST /oauth/token" -> json = "{\"access_token\":\"tok-abc\"}";
                case "GET /api/v2/search" -> {
                    if (!GOOD_TOKEN.equals(auth)) { status = 401; json = "{}"; } else {
                        json = "{\"statuses\":["
                                + "{\"id\":\"1\",\"visibility\":\"public\",\"url\":\"https://x.test/1\","
                                + "\"content\":\"<p>open data</p>\",\"account\":{\"acct\":\"ana\"}},"
                                + "{\"id\":\"2\",\"visibility\":\"private\",\"url\":\"https://x.test/2\","
                                + "\"content\":\"privado\",\"account\":{\"acct\":\"bob\"}}]}";
                    }
                }
                case "POST /api/v1/statuses" -> {
                    if (!GOOD_TOKEN.equals(auth)) { status = 401; json = "{}"; } else {
                        json = "{\"id\":\"7\",\"url\":\"https://x.test/7\",\"content\":\"<p>oi</p>\","
                                + "\"account\":{\"acct\":\"me\"}}";
                    }
                }
                case "POST /api/v1/statuses/7/favourite" -> json = "{\"id\":\"7\",\"favourited\":true}";
                case "DELETE /api/v1/statuses/7" -> json = "{\"id\":\"7\"}";
                default -> { status = 404; json = "{}"; }
            }
            return new FakeHttp.Reply(status, json.getBytes(StandardCharsets.UTF_8), Map.of());
        });
        ApiConfig config = new ApiConfig(0, FRONTEND + "/", "http://127.0.0.1:0/api/oauth/callback", false,
                Duration.ofHours(1));
        api = new ApiServer(config, new MastodonBackend(new SessionStore(Duration.ofHours(1)),
                config.redirectUri(), fakeMastodon), true);
    }

    private Resp call(String method, String path, String cookie, String csrf, String body) throws Exception {
        return call(method, path, cookie, csrf, body, FRONTEND);
    }

    private Resp call(String method, String path, String cookie, String csrf, String body, String origin)
            throws Exception {
        var exchange = new FakeExchange(method, path, body);
        if (origin != null) exchange.header("Origin", origin);
        if (cookie != null) exchange.header("Cookie", "poc_sid=" + cookie);
        if (csrf != null) exchange.header("X-Requested-With", csrf);
        if (body != null) exchange.header("Content-Type", "application/json");
        api.handle(exchange);
        return new Resp(exchange.status, exchange.bodyText(), exchange);
    }

    private String loginAndGetSession() throws Exception {
        Resp login = call("GET", "/api/oauth/login?instance=" + instance, null, null, null);
        assertEquals(200, login.status());
        String authUrl = mapper.readTree(login.body()).path("authorizationUrl").asText();
        assertTrue(authUrl.startsWith(instance + "/oauth/authorize?"));
        Matcher state = Pattern.compile("state=([^&]+)").matcher(authUrl);
        assertTrue(state.find());

        Resp callback = call("GET",
                "/api/oauth/callback?code=abc&state=" + state.group(1), null, null, null);
        assertEquals(302, callback.status());
        assertEquals(FRONTEND + "/", callback.header("Location").orElseThrow());
        String setCookie = callback.header("Set-Cookie").orElseThrow();
        assertTrue(setCookie.contains("HttpOnly"));
        assertTrue(setCookie.contains("SameSite=Lax"));
        return setCookie.substring("poc_sid=".length(), setCookie.indexOf(';'));
    }

    @Test
    void fullFlowLoginSearchWriteAndLogout() throws Exception {
        assertEquals(200, call("GET", "/api/health", null, null, null).status());
        assertFalse(mapper.readTree(call("GET", "/api/session", null, null, null).body())
                .path("authenticated").asBoolean());

        String sid = loginAndGetSession();

        JsonNode session = mapper.readTree(call("GET", "/api/session", sid, null, null).body());
        assertTrue(session.path("authenticated").asBoolean());
        assertEquals(instance, session.path("instance").asText());

        JsonNode search = mapper.readTree(call("GET", "/api/search?q=open+data", sid, null, null).body());
        assertEquals(1, search.path("posts").size());
        assertEquals("ana", search.path("posts").get(0).path("account").asText());
        assertEquals("open data", search.path("posts").get(0).path("text").asText());

        Resp created = call("POST", "/api/statuses", sid, "1", "{\"text\":\"oi\"}");
        assertEquals(201, created.status());
        assertEquals("7", mapper.readTree(created.body()).path("id").asText());

        JsonNode fav = mapper.readTree(call("POST", "/api/statuses/7/favourite", sid, "1", null).body());
        assertTrue(fav.path("favourited").asBoolean());

        assertEquals(204, call("DELETE", "/api/statuses/7", sid, "1", null).status());

        assertEquals(204, call("POST", "/api/session/logout", sid, "1", null).status());
        assertEquals(401, call("GET", "/api/search?q=x", sid, null, null).status());
    }

    @Test
    void writesWithoutCsrfHeaderAreForbidden() throws Exception {
        String sid = loginAndGetSession();
        assertEquals(403, call("POST", "/api/statuses", sid, null, "{\"text\":\"oi\"}").status());
        assertEquals(403, call("DELETE", "/api/statuses/7", sid, null, null).status());
    }

    @Test
    void searchWithoutSessionIsUnauthorized() throws Exception {
        assertEquals(401, call("GET", "/api/search?q=x", null, null, null).status());
    }

    @Test
    void invalidCallbackStateIsRejected() throws Exception {
        Resp response = call("GET", "/api/oauth/callback?code=abc&state=falso", null, null, null);
        assertEquals(400, response.status());
        assertTrue(mapper.readTree(response.body()).path("error").asText().contains("expirado"));
    }

    @Test
    void corsAllowsOnlyTheFrontendOrigin() throws Exception {
        Resp response = call("GET", "/api/health", null, null, null);
        assertEquals(FRONTEND, response.header("Access-Control-Allow-Origin").orElseThrow());
        assertEquals("true", response.header("Access-Control-Allow-Credentials").orElseThrow());

        Resp other = call("GET", "/api/health", null, null, null, "https://evil.example");
        assertTrue(other.header("Access-Control-Allow-Origin").isEmpty());
    }

    @Test
    void errorsDoNotLeakTokens() throws Exception {
        String sid = loginAndGetSession();
        Resp response = call("POST", "/api/statuses", sid, "1", "{\"text\":\"\"}");
        assertEquals(400, response.status());
        assertFalse(response.body().contains("tok-abc"));
    }
}
