package dev.henrique.collectoroauth;

import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OauthExtraCoverageTest {

    static class StubHttpClient extends HttpClient {
        int status = 200;
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        IOException ioErr;
        InterruptedException intErr;
        boolean closeErr;

        @Override
        @SuppressWarnings("unchecked")
        public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler)
                throws IOException, InterruptedException {
            if (intErr != null) throw intErr;
            if (ioErr != null) throw ioErr;
            return new HttpResponse<>() {
                @Override public int statusCode() { return status; }
                @Override public HttpRequest request() { return request; }
                @Override public Optional<HttpResponse<T>> previousResponse() { return Optional.empty(); }
                @Override public HttpHeaders headers() { return HttpHeaders.of(Map.of(), (a, b) -> true); }
                @Override public T body() {
                    return (T) new ByteArrayInputStream(body) {
                        @Override public void close() throws IOException {
                            if (closeErr) throw new IOException("close");
                            super.close();
                        }
                    };
                }
                @Override public Optional<SSLSession> sslSession() { return Optional.empty(); }
                @Override public URI uri() { return request.uri(); }
                @Override public Version version() { return Version.HTTP_1_1; }
            };
        }

        @Override public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest r, HttpResponse.BodyHandler<T> h) { return null; }
        @Override public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest r, HttpResponse.BodyHandler<T> h, HttpResponse.PushPromiseHandler<T> p) { return null; }
        @Override public Optional<CookieHandler> cookieHandler() { return Optional.empty(); }
        @Override public Optional<Duration> connectTimeout() { return Optional.empty(); }
        @Override public Redirect followRedirects() { return Redirect.NEVER; }
        @Override public Optional<ProxySelector> proxy() { return Optional.empty(); }
        @Override public SSLContext sslContext() { return null; }
        @Override public SSLParameters sslParameters() { return null; }
        @Override public Optional<Authenticator> authenticator() { return Optional.empty(); }
        @Override public Version version() { return Version.HTTP_1_1; }
        @Override public Optional<Executor> executor() { return Optional.empty(); }
    }

    @Test
    void configCliOAuthSearchAndWriteServicesCoverAllBranches() throws Exception {
        // MastodonConfig branches
        assertThrows(IllegalArgumentException.class, () -> new MastodonConfig(URI.create("https://m.social"), null));
        assertThrows(IllegalArgumentException.class, () -> new MastodonConfig(URI.create("https://m.social"), "   "));
        assertThrows(IllegalArgumentException.class, () -> MastodonConfig.originOf(null));
        assertThrows(IllegalArgumentException.class, () -> MastodonConfig.originOf(URI.create("/nohost")));
        assertThrows(IllegalArgumentException.class, () -> MastodonConfig.originOf(URI.create("//localhost/a")));
        assertThrows(IllegalArgumentException.class, () -> MastodonConfig.originOf(URI.create("https://u:p@m.social")));
        assertThrows(IllegalArgumentException.class, () -> MastodonConfig.originOf(URI.create("ftp://m.social")));
        assertThrows(IllegalArgumentException.class, () -> MastodonConfig.originOf(URI.create("http://m.social")));
        assertEquals("http://localhost:8080", MastodonConfig.originOf(URI.create("http://localhost:8080/a")));
        assertEquals("http://127.0.0.1", MastodonConfig.originOf(URI.create("http://127.0.0.1/a")));
        assertEquals("http://[::1]", MastodonConfig.originOf(URI.create("http://[::1]/a")));
        // Instância HTTPS precisa ser pública e na porta 443 (anti-SSRF).
        for (String bad : new String[] {"https://127.0.0.1", "https://10.0.0.1", "https://172.16.0.1",
                "https://192.168.0.1", "https://169.254.169.254", "https://100.64.0.1",
                "https://192.0.2.1", "https://198.51.100.1", "https://203.0.113.1",
                "https://198.18.0.1", "https://192.88.99.1", "https://0.0.0.1", "https://224.0.0.1",
                "https://[::1]", "https://[fe80::1]", "https://[64:ff9b::a9fe:a9fe]",
                "https://[2001:db8::1]", "https://[2002:0808:0808::1]", "https://localhost",
                "https://sub.localhost", "https://instancia.local", "https://instancia.internal",
                "https://mastodon.social:8443"}) {
            assertThrows(IllegalArgumentException.class,
                    () -> MastodonConfig.originOf(URI.create(bad)), bad);
        }
        assertEquals("https://8.8.8.8", MastodonConfig.originOf(URI.create("https://8.8.8.8")));
        assertEquals("https://mastodon.social:443",
                MastodonConfig.originOf(URI.create("https://mastodon.social:443")));
        assertEquals("https://[2606:4700:4700::1111]",
                MastodonConfig.originOf(URI.create("https://[2606:4700:4700::1111]")));
        java.lang.reflect.Method isLoop = MastodonConfig.class.getDeclaredMethod("isLoopback", String.class);
        isLoop.setAccessible(true);
        assertTrue((Boolean) isLoop.invoke(null, "::1"));
        

        // MastodonCli branches with local HTTP mock server
        HttpServer mockMastodon = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockMastodon.createContext("/api/v2/search", ex -> {
            byte[] b = "{\"statuses\":[{\"id\":\"1\",\"url\":\"https://m/1\",\"content\":\"<p>hi\\nthere</p>\",\"created_at\":\"2024-01-01T00:00:00Z\",\"account\":{\"acct\":\"a\"}},{\"id\":\"2\",\"url\":\"https://m/2\",\"content\":null,\"created_at\":\"2024-01-01T00:00:00Z\",\"account\":{\"acct\":\"b\"}}]}".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, b.length);
            try (OutputStream os = ex.getResponseBody()) { os.write(b); }
        });
        mockMastodon.start();
        String mockOrigin = "http://127.0.0.1:" + mockMastodon.getAddress().getPort();
        try {
            assertEquals(2, MastodonCli.run(new String[0], Map.of()));
            assertEquals(1, MastodonCli.run(new String[]{"java", "not-a-num"}, Map.of()));
            assertEquals(0, MastodonCli.run(new String[]{"open", "data", "5"}, Map.of("MASTODON_INSTANCE", mockOrigin, "MASTODON_ACCESS_TOKEN", "tok")));
            assertEquals(0, MastodonCli.run(new String[]{"open", "data"}, Map.of("MASTODON_INSTANCE", mockOrigin, "MASTODON_ACCESS_TOKEN", "tok")));
        } finally {
            mockMastodon.stop(0);
        }

        // MastodonOAuthClient branches
        MastodonConfig cfg = new MastodonConfig(URI.create("https://mastodon.social"), "tok");
        assertNotNull(new MastodonOAuthClient(cfg));
        StubHttpClient http = new StubHttpClient();
        MastodonOAuthClient oauth = new MastodonOAuthClient("https://mastodon.social", http);

        assertThrows(IllegalArgumentException.class, () -> oauth.registerApp(null, "https://app/cb"));
        assertThrows(IllegalArgumentException.class, () -> oauth.registerApp("  ", "https://app/cb"));
        assertThrows(IllegalArgumentException.class, () -> oauth.registerApp("app", "http://evil.com/cb"));
        assertThrows(IllegalArgumentException.class, () -> oauth.registerApp("app", "ftp://localhost/cb"));
        assertThrows(IllegalArgumentException.class, () -> oauth.registerApp("app", "/relative"));

        http.status = 200;
        http.body = "{\"client_id\":\"id\"}".getBytes(StandardCharsets.UTF_8);
        assertThrows(MastodonException.class, () -> oauth.registerApp("app", "http://localhost/cb"));

        http.body = "{\"client_secret\":\"sec\"}".getBytes(StandardCharsets.UTF_8);
        assertThrows(MastodonException.class, () -> oauth.registerApp("app", "https://app/cb"));

        var app = new MastodonOAuthClient.OAuthApp("cid", "csec", "http://127.0.0.1/cb");
        assertTrue(app.toString().contains("***"));
        assertThrows(IllegalArgumentException.class, () -> oauth.exchangeCode(app, "  "));

        http.body = "{}".getBytes(StandardCharsets.UTF_8);
        assertThrows(MastodonException.class, () -> oauth.exchangeCode(app, "code1"));

        http.status = 199;
        assertThrows(MastodonException.class, () -> oauth.exchangeCode(app, "code1"));

        http.status = 200;
        http.body = "[1,2]".getBytes(StandardCharsets.UTF_8);
        assertThrows(MastodonException.class, () -> oauth.exchangeCode(app, "code1"));

        http.body = "".getBytes(StandardCharsets.UTF_8);
        assertThrows(MastodonException.class, () -> oauth.exchangeCode(app, "code1"));

        http.body = new byte[300_000];
        assertThrows(MastodonException.class, () -> oauth.exchangeCode(app, "code1"));

        http.intErr = new InterruptedException("int");
        assertThrows(MastodonException.class, () -> oauth.exchangeCode(app, "code1"));
        http.intErr = null;
        Thread.interrupted();

        // MastodonSearchService branches
        assertThrows(IllegalArgumentException.class, () -> new MastodonSearchService(null, http));
        MastodonSearchService searchSvc = new MastodonSearchService(cfg, http);
        assertThrows(IllegalArgumentException.class, () -> searchSvc.searchPublicStatuses(null, 10));
        assertThrows(IllegalArgumentException.class, () -> searchSvc.searchPublicStatuses("  ", 10));
        assertThrows(IllegalArgumentException.class, () -> searchSvc.searchPublicStatuses("x".repeat(501), 10));
        assertThrows(IllegalArgumentException.class, () -> searchSvc.searchPublicStatuses("q", 0));
        assertThrows(IllegalArgumentException.class, () -> searchSvc.searchPublicStatuses("q", 41));

        http.body = "{}".getBytes(StandardCharsets.UTF_8);
        for (int st : new int[]{401, 403, 429, 422, 302, 500, 199}) {
            http.status = st;
            assertThrows(MastodonException.class, () -> searchSvc.searchPublicStatuses("q", 5));
        }

        http.intErr = new InterruptedException("int");
        assertThrows(MastodonException.class, () -> searchSvc.searchPublicStatuses("q", 5));
        http.intErr = null;
        Thread.interrupted();

        assertThrows(MastodonException.class, () -> searchSvc.parse("".getBytes(StandardCharsets.UTF_8)));
        assertThrows(MastodonException.class, () -> searchSvc.parse("[]".getBytes(StandardCharsets.UTF_8)));
        assertThrows(MastodonException.class, () -> searchSvc.parse("{\"statuses\":123}".getBytes(StandardCharsets.UTF_8)));

        // MastodonWriteService branches
        assertThrows(IllegalArgumentException.class, () -> new MastodonWriteService(null, http));
        MastodonWriteService writeSvc = new MastodonWriteService(cfg, http);
        assertThrows(IllegalArgumentException.class, () -> writeSvc.publish(null, "public"));
        assertThrows(IllegalArgumentException.class, () -> writeSvc.publish("  ", "public"));
        assertThrows(IllegalArgumentException.class, () -> writeSvc.publish("x".repeat(501), "public"));
        assertThrows(IllegalArgumentException.class, () -> writeSvc.publish("hi", "invalid"));
        assertThrows(IllegalArgumentException.class, () -> writeSvc.favourite(null));
        assertThrows(IllegalArgumentException.class, () -> writeSvc.favourite("bad-id!"));

        for (int st : new int[]{401, 403, 404, 422, 429, 302, 500, 199}) {
            http.status = st;
            assertThrows(MastodonException.class, () -> writeSvc.favourite("123"));
        }

        http.status = 200;
        http.body = "{}".getBytes(StandardCharsets.UTF_8);
        assertThrows(MastodonException.class, () -> writeSvc.publish("hi", null));

        http.body = "".getBytes(StandardCharsets.UTF_8);
        assertDoesNotThrow(() -> writeSvc.delete("123"));

        http.body = "[1]".getBytes(StandardCharsets.UTF_8);
        assertThrows(MastodonException.class, () -> writeSvc.delete("123"));

        http.body = new byte[300_000];
        assertThrows(MastodonException.class, () -> writeSvc.delete("123"));

        http.intErr = new InterruptedException("int");
        assertThrows(MastodonException.class, () -> writeSvc.delete("123"));
        http.intErr = null;
        Thread.interrupted();

        http.ioErr = new IOException("io");
        assertThrows(MastodonException.class, () -> writeSvc.delete("123"));
        http.ioErr = null;
        String edgeStatuses = """
                {"statuses":[{"visibility":"public","id":""},{"visibility":"public","id":"10","url":"   ","uri":"https://m/10","created_at":"   "}]}
                """;
        assertEquals(1, searchSvc.parse(edgeStatuses.getBytes(StandardCharsets.UTF_8)).size());
        http.status = 200;
        http.body = new byte[MastodonSearchService.MAX_RESPONSE_BYTES + 10];
        assertThrows(MastodonException.class, () -> searchSvc.searchPublicStatuses("q", 5));
        java.lang.reflect.Method oneLine = MastodonCli.class.getDeclaredMethod("oneLine", String.class);
        oneLine.setAccessible(true);
        assertEquals("", oneLine.invoke(null, new Object[]{null}));
    }
}
