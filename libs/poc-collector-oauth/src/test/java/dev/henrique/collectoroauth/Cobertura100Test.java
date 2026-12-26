package dev.henrique.collectoroauth;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Cobertura 100%: validações e erros não exercitados pela suíte original. */
class Cobertura100Test {
    private static final MastodonConfig CONFIG =
            new MastodonConfig(URI.create("http://127.0.0.1:9"), "token-teste");

    private static FakeHttp json(String body) {
        return new FakeHttp(req -> FakeHttp.Reply.json(body));
    }

    private static FakeHttp status(int status, String body) {
        return new FakeHttp(req -> new FakeHttp.Reply(status, body.getBytes(StandardCharsets.UTF_8), Map.of()));
    }

    @Test
    void configValidation() {
        assertThrows(IllegalArgumentException.class, () -> new MastodonConfig(null, "t"));
        assertThrows(IllegalArgumentException.class, () -> new MastodonConfig(URI.create("/sem-host"), "t"));
        assertThrows(IllegalArgumentException.class,
                () -> new MastodonConfig(URI.create("https://user@mastodon.social"), "t"));
        assertThrows(IllegalArgumentException.class,
                () -> new MastodonConfig(URI.create("https://mastodon.social"), null));
        assertThrows(IllegalArgumentException.class,
                () -> new MastodonConfig(URI.create("https://mastodon.social"), " "));
        assertThrows(IllegalArgumentException.class,
                () -> new MastodonConfig(URI.create("http://mastodon.social"), "t"));
        assertThrows(IllegalArgumentException.class,
                () -> new MastodonConfig(URI.create("ftp://mastodon.social"), "t"));
        assertThrows(IllegalArgumentException.class,
                () -> new MastodonConfig(URI.create("mastodon.social"), "t"));
        assertEquals("https://mastodon.social",
                new MastodonConfig(URI.create("HTTPS://mastodon.social/caminho"), "t").origin());
        assertEquals("https://mastodon.social:8443",
                new MastodonConfig(URI.create("https://mastodon.social:8443"), "t").origin());
        assertEquals("http://localhost:8080",
                new MastodonConfig(URI.create("http://localhost:8080"), "t").origin());
        assertEquals("http://127.0.0.1", new MastodonConfig(URI.create("http://127.0.0.1"), "t").origin());
        assertEquals("http://[::1]:8080", new MastodonConfig(URI.create("http://[::1]:8080"), "t").origin());
        assertThrows(IllegalArgumentException.class,
                () -> new MastodonConfig(URI.create("//mastodon.social"), "t"));
        assertTrue(CONFIG.toString().contains("accessToken=***"));
        assertFalse(CONFIG.toString().contains("token-teste"));
    }

    @Test
    void cliRunVariants() {
        var out = new ByteArrayOutputStream();
        var err = new ByteArrayOutputStream();
        Map<String, String> env = Map.of("MASTODON_ACCESS_TOKEN", "token");
        MastodonCli.Searcher searcher = (query, limit) -> List.of(
                new MastodonPost("1", "https://m/1", "ana", "linha1\nlinha2\tfim", Instant.parse("2026-11-05T00:00:00Z")),
                new MastodonPost("2", "https://m/2", "bia", null, null));
        assertEquals(2, MastodonCli.run(new String[]{}, env, ps(out), ps(err), c -> searcher));
        assertEquals(0, MastodonCli.run(new String[]{"cidade"}, env, ps(out), ps(err), c -> searcher));
        assertTrue(out.toString(StandardCharsets.UTF_8).contains("Total: 2"));
        assertTrue(out.toString(StandardCharsets.UTF_8).contains("linha1 linha2 fim"));
        // limite numérico no fim e query composta
        var captura = new String[1];
        MastodonCli.Searcher capturaSearcher = (query, limit) -> {
            captura[0] = query + "|" + limit;
            return List.of();
        };
        assertEquals(0, MastodonCli.run(new String[]{"open", "data", "5"}, env, ps(out), ps(err),
                c -> capturaSearcher));
        assertEquals("open data|5", captura[0]);
        assertEquals(0, MastodonCli.run(new String[]{"open", "data"}, env, ps(out), ps(err),
                c -> capturaSearcher));
        assertEquals("open data|20", captura[0]);
        // erros: sem token, instância inválida, MastodonException
        assertEquals(1, MastodonCli.run(new String[]{"x"}, Map.of(), ps(out), ps(err), c -> searcher));
        assertEquals(1, MastodonCli.run(new String[]{"x"},
                Map.of("MASTODON_ACCESS_TOKEN", "t", "MASTODON_INSTANCE", "http://example.org"),
                ps(out), ps(err), c -> searcher));
        assertEquals(1, MastodonCli.run(new String[]{"x"}, env, ps(out), ps(err),
                c -> (q, l) -> { throw new MastodonException("falhou"); }));
        assertTrue(err.toString(StandardCharsets.UTF_8).contains("Erro: falhou"));
    }

    private static PrintStream ps(ByteArrayOutputStream out) {
        return new PrintStream(out, true, StandardCharsets.UTF_8);
    }

    @Test
    void oauthClientValidationAndErrors() {
        var app = new MastodonOAuthClient.OAuthApp("id", "segredo", "https://app.example/callback");
        assertTrue(app.toString().contains("clientSecret=***"));
        new MastodonOAuthClient(CONFIG);
        new MastodonOAuthClient(URI.create("https://mastodon.social"));
        var client = new MastodonOAuthClient("http://127.0.0.1:9",
                json("{\"client_id\":\"cid\",\"client_secret\":\"cs\",\"access_token\":\"tok\"}"));
        assertEquals("cid", client.registerApp("app", "https://app.example/callback").clientId());
        assertEquals("cid", client.registerApp("app", "http://127.0.0.1:8080/callback").clientId());
        assertEquals("cid", client.registerApp("app", "http://localhost:8080/callback").clientId());
        assertThrows(IllegalArgumentException.class, () -> client.registerApp(null, "https://a/cb"));
        assertThrows(IllegalArgumentException.class, () -> client.registerApp(" ", "https://a/cb"));
        assertThrows(IllegalArgumentException.class, () -> client.registerApp("app", "http://example.org/cb"));
        assertThrows(IllegalArgumentException.class, () -> client.registerApp("app", "ftp://example.org/cb"));
        assertThrows(IllegalArgumentException.class, () -> client.registerApp("app", "/callback"));
        assertThrows(IllegalArgumentException.class, () -> client.registerApp("app", "http://[::1]/cb"));
        assertThrows(IllegalArgumentException.class, () -> client.registerApp("app", "http:///cb"));
        var auth = client.authorizationRequest(app);
        assertTrue(auth.url().toString().contains("state=" + auth.state()));
        assertEquals("tok", client.exchangeCode(app, "codigo"));
        assertThrows(IllegalArgumentException.class, () -> client.exchangeCode(app, null));
        assertThrows(IllegalArgumentException.class, () -> client.exchangeCode(app, " "));
        // respostas sem campos
        var semId = new MastodonOAuthClient("http://127.0.0.1:9", json("{\"client_secret\":\"cs\"}"));
        assertThrows(MastodonException.class, () -> semId.registerApp("app", "https://a/cb"));
        var semSecret = new MastodonOAuthClient("http://127.0.0.1:9", json("{\"client_id\":\"cid\"}"));
        assertThrows(MastodonException.class, () -> semSecret.registerApp("app", "https://a/cb"));
        var semToken = new MastodonOAuthClient("http://127.0.0.1:9", json("{}"));
        assertThrows(MastodonException.class, () -> semToken.exchangeCode(app, "codigo"));
        // status, json malformado, array, vazio, grande, rede, interrupção
        assertThrows(MastodonException.class,
                () -> new MastodonOAuthClient("http://127.0.0.1:9", status(500, "{}")).exchangeCode(app, "c"));
        assertThrows(MastodonException.class,
                () -> new MastodonOAuthClient("http://127.0.0.1:9", status(199, "{}")).exchangeCode(app, "c"));
        assertThrows(MastodonException.class,
                () -> new MastodonOAuthClient("http://127.0.0.1:9", json("oops")).exchangeCode(app, "c"));
        assertThrows(MastodonException.class,
                () -> new MastodonOAuthClient("http://127.0.0.1:9", json("[]")).exchangeCode(app, "c"));
        assertThrows(MastodonException.class,
                () -> new MastodonOAuthClient("http://127.0.0.1:9", json("")).exchangeCode(app, "c"));
        assertThrows(MastodonException.class,
                () -> new MastodonOAuthClient("http://127.0.0.1:9", json("null")).exchangeCode(app, "c"));
        byte[] grande = new byte[256 * 1024 + 1];
        java.util.Arrays.fill(grande, (byte) ' ');
        assertThrows(MastodonException.class, () -> new MastodonOAuthClient("http://127.0.0.1:9",
                new FakeHttp(req -> new FakeHttp.Reply(200, grande, Map.of()))).exchangeCode(app, "c"));
        assertThrows(MastodonException.class, () -> new MastodonOAuthClient("http://127.0.0.1:9",
                new FakeHttp(req -> { throw new java.io.IOException("rede"); })).exchangeCode(app, "c"));
        var interrompido = new MastodonOAuthClient("http://127.0.0.1:9",
                new FakeHttp(req -> { throw new InterruptedException("pare"); }));
        assertThrows(MastodonException.class, () -> interrompido.exchangeCode(app, "c"));
        assertTrue(Thread.interrupted());
    }

    @Test
    void searchValidationStatusAndParsing() {
        new MastodonSearchService(CONFIG);
        assertThrows(IllegalArgumentException.class, () -> new MastodonSearchService(null, json("{}")));
        var service = new MastodonSearchService(CONFIG, json(
                "{\"statuses\":["
                        + "{\"id\":\"1\",\"visibility\":\"public\",\"url\":\"https://m/1\",\"content\":\"<p>Oi<br>mundo</p>\",\"created_at\":\"2026-11-05T00:00:00Z\",\"account\":{\"acct\":\"ana\"}},"
                        + "{\"id\":\"1\",\"visibility\":\"public\",\"url\":\"https://m/dup\",\"content\":\"dup\"},"
                        + "{\"id\":\"2\",\"visibility\":\"private\",\"url\":\"https://m/2\",\"content\":\"privado\"},"
                        + "{\"visibility\":\"public\",\"content\":\"sem id\"},"
                        + "{\"id\":\"3\",\"visibility\":\"public\",\"uri\":\"https://m/3\",\"content\":\"&nbsp;&quot;&#39;&lt;&gt;&amp;\",\"created_at\":\"ontem\"},"
                        + "{\"id\":\"4\",\"visibility\":\"public\",\"url\":\" \",\"uri\":\"https://m/4\",\"content\":\"x\",\"created_at\":\" \"}"
                        + "]}"));
        var posts = service.searchPublicStatuses(" cidade ", 20);
        assertEquals(3, posts.size());
        assertEquals("Oi\nmundo", posts.get(0).text());
        assertEquals("https://m/3", posts.get(1).url());
        assertEquals("\"'<>&", posts.get(1).text());
        assertNull(posts.get(1).createdAt());
        assertEquals("https://m/4", posts.get(2).url());
        assertThrows(IllegalArgumentException.class, () -> service.searchPublicStatuses(null, 20));
        assertThrows(IllegalArgumentException.class, () -> service.searchPublicStatuses(" ", 20));
        assertThrows(IllegalArgumentException.class, () -> service.searchPublicStatuses("x".repeat(501), 20));
        assertThrows(IllegalArgumentException.class, () -> service.searchPublicStatuses("x", 0));
        assertThrows(IllegalArgumentException.class, () -> service.searchPublicStatuses("x", 41));
        for (int status : new int[]{401, 403, 429, 422, 301, 500, 199}) {
            var s = new MastodonSearchService(CONFIG, status(status, "{}"));
            assertThrows(MastodonException.class, () -> s.searchPublicStatuses("x", 20), "status " + status);
        }
        // parse malformado
        for (String body : List.of("oops", "[]", "{}", "{\"statuses\":{}}", "", "null")) {
            var s = new MastodonSearchService(CONFIG, json(body));
            assertThrows(MastodonException.class, () -> s.searchPublicStatuses("x", 20), body);
        }
        byte[] grande = new byte[MastodonSearchService.MAX_RESPONSE_BYTES + 1];
        java.util.Arrays.fill(grande, (byte) ' ');
        var grandeService = new MastodonSearchService(CONFIG,
                new FakeHttp(req -> new FakeHttp.Reply(200, grande, Map.of())));
        assertThrows(MastodonException.class, () -> grandeService.searchPublicStatuses("x", 20));
        var rede = new MastodonSearchService(CONFIG,
                new FakeHttp(req -> { throw new java.io.IOException("rede"); }));
        assertThrows(MastodonException.class, () -> rede.searchPublicStatuses("x", 20));
        var interrompido = new MastodonSearchService(CONFIG,
                new FakeHttp(req -> { throw new InterruptedException("pare"); }));
        assertThrows(MastodonException.class, () -> interrompido.searchPublicStatuses("x", 20));
        assertTrue(Thread.interrupted());
        assertEquals("a\nb\nc", MastodonSearchService.htmlToText("<p>a</p><p>b</p>c"));
    }

    @Test
    void writeValidationStatusAndParsing() {
        new MastodonWriteService(CONFIG);
        assertThrows(IllegalArgumentException.class, () -> new MastodonWriteService(null, json("{}")));
        var service = new MastodonWriteService(CONFIG, json(
                "{\"id\":\"9\",\"url\":\"https://m/9\",\"content\":\"<p>Oi</p>\",\"favourited\":true}"));
        assertEquals("9", service.publish(" Oi ", null).id());
        assertEquals("9", service.publish("Oi", "unlisted").id());
        assertTrue(service.favourite("9"));
        service.delete("9");
        assertThrows(IllegalArgumentException.class, () -> service.publish(null, "public"));
        assertThrows(IllegalArgumentException.class, () -> service.publish(" ", "public"));
        assertThrows(IllegalArgumentException.class, () -> service.publish("x".repeat(501), "public"));
        assertThrows(IllegalArgumentException.class, () -> service.publish("Oi", "segredo"));
        assertThrows(IllegalArgumentException.class, () -> service.favourite(null));
        assertThrows(IllegalArgumentException.class, () -> service.favourite("a b"));
        assertThrows(IllegalArgumentException.class, () -> service.delete(""));
        assertThrows(IllegalArgumentException.class, () -> service.delete("x".repeat(65)));
        var semId = new MastodonWriteService(CONFIG, json("{}"));
        assertThrows(MastodonException.class, () -> semId.publish("Oi", "public"));
        var vazio = new MastodonWriteService(CONFIG, status(200, ""));
        assertFalse(vazio.favourite("9"));
        vazio.delete("9");
        for (int status : new int[]{401, 403, 404, 422, 429, 301, 500, 199}) {
            var s = new MastodonWriteService(CONFIG, status(status, "{}"));
            assertThrows(MastodonException.class, () -> s.favourite("9"), "status " + status);
        }
        for (String body : List.of("oops", "[]", "null")) {
            var s = new MastodonWriteService(CONFIG, json(body));
            assertThrows(MastodonException.class, () -> s.favourite("9"), body);
        }
        byte[] grande = new byte[256 * 1024 + 1];
        java.util.Arrays.fill(grande, (byte) ' ');
        var grandeService = new MastodonWriteService(CONFIG,
                new FakeHttp(req -> new FakeHttp.Reply(200, grande, Map.of())));
        assertThrows(MastodonException.class, () -> grandeService.favourite("9"));
        var rede = new MastodonWriteService(CONFIG,
                new FakeHttp(req -> { throw new java.io.IOException("rede"); }));
        assertThrows(MastodonException.class, () -> rede.favourite("9"));
        var interrompido = new MastodonWriteService(CONFIG,
                new FakeHttp(req -> { throw new InterruptedException("pare"); }));
        assertThrows(MastodonException.class, () -> interrompido.favourite("9"));
        assertTrue(Thread.interrupted());
    }
}
