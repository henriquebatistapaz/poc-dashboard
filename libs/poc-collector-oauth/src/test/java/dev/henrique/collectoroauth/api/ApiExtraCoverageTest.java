package dev.henrique.collectoroauth.api;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ApiExtraCoverageTest {

    @Test
    void apiConfigSessionStoreBackendAndServerCoverAllBranches() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> new ApiConfig(-1, "http://localhost:5173", "http://localhost/cb", false, Duration.ofHours(1)));
        assertThrows(IllegalArgumentException.class, () -> new ApiConfig(70000, "http://localhost:5173", "http://localhost/cb", false, Duration.ofHours(1)));
        assertThrows(IllegalArgumentException.class, () -> new ApiConfig(8080, "/nohost", "http://localhost/cb", false, Duration.ofHours(1)));
        assertThrows(IllegalArgumentException.class, () -> new ApiConfig(8080, "ftp://localhost", "http://localhost/cb", false, Duration.ofHours(1)));
        assertThrows(IllegalArgumentException.class, () -> new ApiConfig(8080, "https://user:pass@localhost", "http://localhost/cb", false, Duration.ofHours(1)));
        assertThrows(IllegalArgumentException.class, () -> new ApiConfig(8080, "http://localhost", "http://localhost/cb", false, null));
        assertThrows(IllegalArgumentException.class, () -> new ApiConfig(8080, "http://localhost", "http://localhost/cb", false, Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new ApiConfig(8080, "http://localhost", "http://localhost/cb", false, Duration.ofSeconds(-1)));

        ApiConfig cfgNoPort = new ApiConfig(0, "http://localhost/", "http://127.0.0.1/cb", true, Duration.ofHours(1));
        assertEquals("http://localhost", cfgNoPort.frontendOrigin());

        ApiServer started = ApiMain.startServer(Map.of("PORT", "0"));
        started.close();

        // SessionStore branches
        SessionStore store = new SessionStore(Duration.ofMillis(1));
        String sid = store.create("https://m.social", "tok");
        assertTrue(new SessionStore.Session("https://m.social", "tok", java.time.Instant.now()).toString().contains("***"));
        Thread.sleep(5);
        assertTrue(store.find(sid).isEmpty());
        assertTrue(store.find(null).isEmpty());
        store.remove(null);
        store.remove("nonexistent");
        assertTrue(store.takePending(null).isEmpty());
        assertTrue(store.takePending("missing").isEmpty());

        // Expired pending login branch via reflection
        java.lang.reflect.Field pendingField = SessionStore.class.getDeclaredField("pending");
        pendingField.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, SessionStore.PendingLogin> pendingMap = (Map<String, SessionStore.PendingLogin>) pendingField.get(store);
        pendingMap.put("expState", new SessionStore.PendingLogin("https://m.social", null, "verifier", java.time.Instant.now().minusSeconds(10)));
        assertTrue(store.takePending("expState").isEmpty());
        assertFalse(new SessionStore.PendingLogin("https://m.social", null, "verifier-secreto",
                java.time.Instant.now()).toString().contains("verifier-secreto"));
        // Teto de logins pendentes e de sessões (com expurgo de expirados).
        SessionStore capped = new SessionStore(Duration.ofHours(1));
        for (int i = 0; i < SessionStore.MAX_PENDING; i++) {
            capped.putPending("state-" + i, null, "https://m.social", "v");
        }
        assertThrows(IllegalStateException.class,
                () -> capped.putPending("state-extra", null, "https://m.social", "v"));
        assertTrue(capped.takePending("state-0").isPresent());
        assertTrue(capped.takePending("state-0").isEmpty());
        java.lang.reflect.Field sessionsField = SessionStore.class.getDeclaredField("sessions");
        sessionsField.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, SessionStore.Session> sessionsMap =
                (Map<String, SessionStore.Session>) sessionsField.get(capped);
        for (int i = 0; i < SessionStore.MAX_SESSIONS; i++) {
            sessionsMap.put("sid-" + i, new SessionStore.Session("https://m.social", "tok",
                    java.time.Instant.now().plusSeconds(3600)));
        }
        assertThrows(IllegalStateException.class, () -> capped.create("https://m.social", "tok"));
        sessionsMap.replaceAll((id, session) -> new SessionStore.Session(session.origin(),
                session.accessToken(), java.time.Instant.now().minusSeconds(10)));
        assertNotNull(capped.create("https://m.social", "tok"));

        // MastodonBackend branches
        MastodonBackend backend = new MastodonBackend(new SessionStore(Duration.ofHours(1)), "http://127.0.0.1/cb");
        assertThrows(IllegalArgumentException.class, () -> backend.startLogin(null));
        assertThrows(IllegalArgumentException.class, () -> backend.startLogin("  "));
        java.lang.reflect.Field appsField = MastodonBackend.class.getDeclaredField("apps");
        appsField.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, dev.henrique.collectoroauth.MastodonOAuthClient.OAuthApp> appsMap = (Map<String, dev.henrique.collectoroauth.MastodonOAuthClient.OAuthApp>) appsField.get(backend);
        appsMap.put("https://mastodon.social", new dev.henrique.collectoroauth.MastodonOAuthClient.OAuthApp("cid", "csec", "http://127.0.0.1/cb"));
        assertTrue(backend.startLogin("https://mastodon.social").contains("client_id=cid"));
        for (int i = 0; i < 100; i++) {
            appsMap.put("https://instancia-" + i + ".example",
                    new dev.henrique.collectoroauth.MastodonOAuthClient.OAuthApp("cid", "csec", "http://127.0.0.1/cb"));
        }
        assertThrows(ApiException.class, () -> backend.startLogin("https://outra.example"));

        assertTrue(ApiServer.params(null).isEmpty());
        assertTrue(ApiServer.params("").isEmpty());
        assertEquals("", ApiServer.params("flag&k=v").get("flag"));

        ApiServer srv = new ApiServer(cfgNoPort, backend);
        srv.start();
        String base = "http://127.0.0.1:" + srv.port();
        HttpClient client = HttpClient.newHttpClient();
        try {
            var optResp = client.send(HttpRequest.newBuilder(URI.create(base + "/api/session"))
                    .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                    .header("Origin", "http://localhost")
                    .build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(204, optResp.statusCode());

            for (String path : new String[]{"/api/health", "/api/oauth/start", "/api/oauth/callback", "/api/session", "/api/search", "/api/statuses/123/favourite"}) {
                client.send(HttpRequest.newBuilder(URI.create(base + path)).DELETE().build(), HttpResponse.BodyHandlers.ofString());
            }
            for (String path : new String[]{"/api/session/logout", "/api/statuses", "/api/statuses/123", "/api/statuses/123/sub/extra"}) {
                client.send(HttpRequest.newBuilder(URI.create(base + path)).GET().build(), HttpResponse.BodyHandlers.ofString());
            }
            client.send(HttpRequest.newBuilder(URI.create(base + "/api/session/logout")).POST(HttpRequest.BodyPublishers.noBody()).header("X-Requested-With", "   ").build(), HttpResponse.BodyHandlers.ofString());
            client.send(HttpRequest.newBuilder(URI.create(base + "/api/oauth/start")).GET().build(), HttpResponse.BodyHandlers.ofString());
            client.send(HttpRequest.newBuilder(URI.create(base + "/api/oauth/start?instance=%20")).GET().build(), HttpResponse.BodyHandlers.ofString());

            var notFound = client.send(HttpRequest.newBuilder(URI.create(base + "/api/unknown")).GET().build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(404, notFound.statusCode());

            var cbErr = client.send(HttpRequest.newBuilder(URI.create(base + "/api/oauth/callback?error=access_denied")).GET().build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(400, cbErr.statusCode());

            SessionStore s2 = new SessionStore(Duration.ofHours(1));
            String validSid = s2.create("http://127.0.0.1:1", "tok");
            ApiServer srv2 = new ApiServer(cfgNoPort, new MastodonBackend(s2, "http://127.0.0.1/cb"));
            srv2.start();
            String base2 = "http://127.0.0.1:" + srv2.port();
            try {
                // Missing Content-Type
                var r415NoCt = client.send(HttpRequest.newBuilder(URI.create(base2 + "/api/statuses"))
                        .POST(HttpRequest.BodyPublishers.ofString("{}"))
                        .header("X-Requested-With", "1")
                        .header("Cookie", "other=1; poc_sid=" + validSid)
                        .build(), HttpResponse.BodyHandlers.ofString());
                assertEquals(415, r415NoCt.statusCode());

                var r415 = client.send(HttpRequest.newBuilder(URI.create(base2 + "/api/statuses"))
                        .POST(HttpRequest.BodyPublishers.ofString("{}"))
                        .header("X-Requested-With", "1")
                        .header("Cookie", "other=1; poc_sid=" + validSid)
                        .header("Content-Type", "text/plain")
                        .build(), HttpResponse.BodyHandlers.ofString());
                assertEquals(415, r415.statusCode());

                var r413 = client.send(HttpRequest.newBuilder(URI.create(base2 + "/api/statuses"))
                        .POST(HttpRequest.BodyPublishers.ofString("x".repeat(20_000)))
                        .header("X-Requested-With", "1")
                        .header("Cookie", "poc_sid=" + validSid)
                        .header("Content-Type", "application/json")
                        .build(), HttpResponse.BodyHandlers.ofString());
                assertEquals(413, r413.statusCode());

                var r400Empty = client.send(HttpRequest.newBuilder(URI.create(base2 + "/api/statuses"))
                        .POST(HttpRequest.BodyPublishers.ofString(""))
                        .header("X-Requested-With", "1")
                        .header("Cookie", "poc_sid=" + validSid)
                        .header("Content-Type", "application/json")
                        .build(), HttpResponse.BodyHandlers.ofString());
                assertEquals(400, r400Empty.statusCode());

                var r400NonText = client.send(HttpRequest.newBuilder(URI.create(base2 + "/api/statuses"))
                        .POST(HttpRequest.BodyPublishers.ofString("{\"text\":123,\"visibility\":456}"))
                        .header("X-Requested-With", "1")
                        .header("Cookie", "poc_sid=" + validSid)
                        .header("Content-Type", "application/json")
                        .build(), HttpResponse.BodyHandlers.ofString());
                assertEquals(400, r400NonText.statusCode());

                var r400Json = client.send(HttpRequest.newBuilder(URI.create(base2 + "/api/statuses"))
                        .POST(HttpRequest.BodyPublishers.ofString("[1,2]"))
                        .header("X-Requested-With", "1")
                        .header("Cookie", "poc_sid=" + validSid)
                        .header("Content-Type", "application/json")
                        .build(), HttpResponse.BodyHandlers.ofString());
                assertEquals(400, r400Json.statusCode());

                var rBadInt = client.send(HttpRequest.newBuilder(URI.create(base2 + "/api/search?q=java&limit=abc"))
                        .GET()
                        .header("Cookie", "poc_sid=" + validSid)
                        .build(), HttpResponse.BodyHandlers.ofString());
                assertEquals(400, rBadInt.statusCode());

                var r502 = client.send(HttpRequest.newBuilder(URI.create(base2 + "/api/search?q=java"))
                        .GET()
                        .header("Cookie", "poc_sid=" + validSid)
                        .build(), HttpResponse.BodyHandlers.ofString());
                assertEquals(502, r502.statusCode());

                var r502Lim = client.send(HttpRequest.newBuilder(URI.create(base2 + "/api/search?q=java&limit=5"))
                        .GET()
                        .header("Cookie", "poc_sid=" + validSid)
                        .build(), HttpResponse.BodyHandlers.ofString());
                assertEquals(502, r502Lim.statusCode());

                var r502Pub = client.send(HttpRequest.newBuilder(URI.create(base2 + "/api/statuses"))
                        .POST(HttpRequest.BodyPublishers.ofString("""
{"text":"hi","visibility":"public"}
"""))
                        .header("X-Requested-With", "1")
                        .header("Cookie", "poc_sid=" + validSid)
                        .header("Content-Type", "application/json")
                        .build(), HttpResponse.BodyHandlers.ofString());
                assertEquals(502, r502Pub.statusCode());

                var r401NoSid = client.send(HttpRequest.newBuilder(URI.create(base2 + "/api/search?q=java"))
                        .GET()
                        .header("Cookie", "other=1")
                        .build(), HttpResponse.BodyHandlers.ofString());
                assertEquals(401, r401NoSid.statusCode());

                java.lang.reflect.Method postJson = ApiServer.class.getDeclaredMethod("postJson", dev.henrique.collectoroauth.MastodonPost.class);
                postJson.setAccessible(true);
                postJson.invoke(srv2, new dev.henrique.collectoroauth.MastodonPost("1", "https://m/1", "a", "t", null));

                java.lang.reflect.Method cookieHdr = ApiServer.class.getDeclaredMethod("sessionCookieHeader", String.class);
                cookieHdr.setAccessible(true);
                assertTrue(((String) cookieHdr.invoke(srv2, "s1")).contains("Secure"));
            } finally {
                srv2.close();
            }
        } finally {
            srv.close();
        }
    }
}
