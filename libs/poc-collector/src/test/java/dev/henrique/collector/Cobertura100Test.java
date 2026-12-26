package dev.henrique.collector;

import static org.junit.jupiter.api.Assertions.*;

import dev.henrique.collector.feed.FeedItem;
import dev.henrique.collector.feed.RssFeedParser;
import dev.henrique.collector.service.CollectorScheduler;
import dev.henrique.collector.service.CollectorStateStore;
import dev.henrique.collector.service.SecretBox;
import dev.henrique.collector.source.*;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Cobertura 100%: caminhos de erro e branches que a suíte original não exercitava. */
class Cobertura100Test {
    private static final String API_KEY = "test-api-key-that-is-longer-than-32-bytes";
    @TempDir Path dir;

    private CollectorService wordpressService() {
        String atom = """
                <feed xmlns="http://www.w3.org/2005/Atom"><entry><id>e1</id><title>Oi</title>
                <link href="https://example.org/1"/><published>2026-11-05T00:00:00Z</published></entry></feed>""";
        var wp = new WordPressFeedCollector(uri -> atom.getBytes(StandardCharsets.UTF_8), new RssFeedParser());
        return new CollectorService(new SourceRegistry(), null, wp);
    }

    private CollectorApiServer api(CollectorService collector, CollectorStateStore store) {
        return new CollectorApiServer(collector, store, new SecretBox(new byte[32]), API_KEY, 30);
    }

    private static FakeExchange call(CollectorApiServer api, String method, String path, String body,
                                     String auth) throws Exception {
        var exchange = new FakeExchange(method, path, body);
        if (auth != null) exchange.header("Authorization", auth);
        api.handle(exchange);
        return exchange;
    }

    private static FakeExchange auth(CollectorApiServer api, String method, String path, String body) throws Exception {
        return call(api, method, path, body, "Bearer " + API_KEY);
    }

    @Test
    void apiCoversAllRoutesAndErrors() throws Exception {
        var store = new CollectorStateStore(dir.resolve("data.json"));
        try (var api = api(wordpressService(), store)) {
            // auth variants
            assertEquals(401, call(api, "GET", "/v1/sources", null, "Basic x").status);
            assertEquals(401, call(api, "GET", "/v1/sources", null, "Bearer wrong").status);
            // collect once success
            var collected = auth(api, "POST", "/v1/collections", "{\"source\":\"wordpress\",\"input\":\"cidade\"}");
            assertEquals(200, collected.status);
            assertTrue(collected.bodyText().contains("\"count\":1"));
            // list items variants
            assertEquals(200, auth(api, "GET", "/v1/items", null).status);
            assertEquals(200, auth(api, "GET", "/v1/items?limit=5&source=WORDPRESS", null).status);
            assertEquals(200, auth(api, "GET", "/v1/items?flag&limit=1", null).status);
            assertEquals(200, auth(api, "GET", "/v1/items?", null).status);
            assertEquals(400, auth(api, "GET", "/v1/items?limit=0", null).status);
            assertEquals(400, auth(api, "GET", "/v1/items?limit=501", null).status);
            assertEquals(400, auth(api, "GET", "/v1/items?limit=abc", null).status);
            assertEquals(400, auth(api, "GET", "/v1/items?source=NOPE", null).status);
            // unknown route / method
            assertEquals(404, auth(api, "GET", "/v1/nope", null).status);
            assertEquals(404, auth(api, "POST", "/health", null).status);
            // body errors
            assertEquals(400, auth(api, "POST", "/v1/collections", "not-json").status);
            assertEquals(400, auth(api, "POST", "/v1/collections", "[1]").status);
            assertEquals(400, auth(api, "POST", "/v1/collections", "").status);
            assertEquals(400, auth(api, "POST", "/v1/collections", "null").status);
            assertEquals(400, auth(api, "POST", "/v1/collections", "   ").status);
            assertEquals(404, auth(api, "DELETE", "/v1/feeds", null).status);
            assertEquals(400, auth(api, "POST", "/v1/collections", "{\"source\":\"WORDPRESS\"}").status);
            assertEquals(400, auth(api, "POST", "/v1/collections", "{\"source\":1,\"input\":\"x\"}").status);
            assertEquals(400, auth(api, "POST", "/v1/collections", "{\"source\":\" \",\"input\":\"x\"}").status);
            assertEquals(400, auth(api, "POST", "/v1/collections", "{\"source\":\"NOPE\",\"input\":\"x\"}").status);
            String big = "{\"source\":\"WORDPRESS\",\"input\":\"" + "x".repeat(9000) + "\"}";
            assertEquals(400, auth(api, "POST", "/v1/collections", big).status);
            // disabled source collect -> 422
            assertEquals(422, auth(api, "POST", "/v1/collections", "{\"source\":\"ISSUU\",\"input\":\"x\"}").status);
            // create feed interval errors
            assertEquals(400, auth(api, "POST", "/v1/feeds",
                    "{\"source\":\"WORDPRESS\",\"input\":\"x\",\"intervalSeconds\":10}").status);
            assertEquals(400, auth(api, "POST", "/v1/feeds",
                    "{\"source\":\"WORDPRESS\",\"input\":\"x\",\"intervalSeconds\":999999}").status);
            // two feeds -> comma in list
            assertEquals(201, auth(api, "POST", "/v1/feeds", "{\"source\":\"WORDPRESS\",\"input\":\"a\"}").status);
            assertEquals(201, auth(api, "POST", "/v1/feeds",
                    "{\"source\":\"GOOGLE_NEWS\",\"input\":\"b\",\"intervalSeconds\":300}").status);
            var feeds = auth(api, "GET", "/v1/feeds", null);
            assertTrue(feeds.bodyText().contains("},{"));
            // delete errors
            assertEquals(404, auth(api, "DELETE", "/v1/feeds/inexistente", null).status);
            assertEquals(400, auth(api, "DELETE", "/v1/feeds/", null).status);
            assertEquals(400, auth(api, "DELETE", "/v1/feeds/a/b", null).status);
        }
        // internal error: fetcher explode -> 500
        var store2 = new CollectorStateStore(dir.resolve("data2.json"));
        var wpQuebrado = new WordPressFeedCollector(
                uri -> { throw new IllegalStateException("boom"); }, new RssFeedParser());
        try (var api = api(new CollectorService(new SourceRegistry(), null, wpQuebrado), store2)) {
            assertEquals(500, auth(api, "POST", "/v1/collections",
                    "{\"source\":\"WORDPRESS\",\"input\":\"x\"}").status);
        }
        // UNVERIFIED capability blocks feed creation
        var registry = new SourceRegistry();
        registry.register(CollectorSource.WORDPRESS, CapabilityStatus.UNVERIFIED, "sem prova");
        var store3 = new CollectorStateStore(dir.resolve("data3.json"));
        try (var api = api(new CollectorService(registry, null, null), store3)) {
            assertEquals(422, auth(api, "POST", "/v1/feeds", "{\"source\":\"WORDPRESS\",\"input\":\"x\"}").status);
        }
    }

    @Test
    void apiConstructorValidationAndSocketLifecycle() throws Exception {
        var store = new CollectorStateStore(dir.resolve("data.json"));
        var secret = new SecretBox(new byte[32]);
        var collector = wordpressService();
        assertThrows(IllegalArgumentException.class,
                () -> new CollectorApiServer(collector, store, secret, null, 30));
        assertThrows(IllegalArgumentException.class,
                () -> new CollectorApiServer(collector, store, secret, "curta", 30));
        assertThrows(IllegalArgumentException.class,
                () -> new CollectorApiServer(collector, store, secret, API_KEY, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new CollectorApiServer(collector, store, secret, API_KEY, 3651));
        assertThrows(IllegalArgumentException.class, () -> new CollectorApiServer(
                new InetSocketAddress("127.0.0.1", 0), collector, store, secret, null, 30));
        assertThrows(IllegalArgumentException.class, () -> new CollectorApiServer(
                new InetSocketAddress("127.0.0.1", 0), collector, store, secret, "curta", 30));
        assertThrows(IllegalArgumentException.class, () -> new CollectorApiServer(
                new InetSocketAddress("127.0.0.1", 0), collector, store, secret, API_KEY, 3651));
        assertThrows(IllegalArgumentException.class, () -> new CollectorApiServer(
                new InetSocketAddress("127.0.0.1", 0), collector, store, secret, API_KEY, 0));
        // socket real só bind/start/close, sem cliente TCP
        try (var api = new CollectorApiServer(new InetSocketAddress("127.0.0.1", 0),
                collector, store, secret, API_KEY, 30)) {
            api.start();
            assertTrue(api.address().getPort() > 0);
        }
    }

    @Test
    void configFromEnvironmentDefaultsCustomAndInvalid() {
        var padrao = CollectorApiServer.configFrom(Map.of());
        assertEquals(30, padrao.retentionDays());
        assertEquals(8090, padrao.port());
        assertEquals("127.0.0.1", padrao.bind());
        assertEquals(Path.of("collector-data.json"), padrao.dataFile());
        assertNull(padrao.secretKey());
        assertNull(padrao.apiKey());
        var custom = CollectorApiServer.configFrom(Map.of(
                "COLLECTOR_SECRET_KEY", "s", "COLLECTOR_API_KEY", "k",
                "COLLECTOR_RETENTION_DAYS", "7", "COLLECTOR_PORT", "9000",
                "COLLECTOR_BIND", "0.0.0.0", "COLLECTOR_DATA_FILE", "/tmp/x.json"));
        assertEquals(7, custom.retentionDays());
        assertEquals(9000, custom.port());
        assertEquals("s", custom.secretKey());
        assertThrows(IllegalArgumentException.class,
                () -> CollectorApiServer.configFrom(Map.of("COLLECTOR_PORT", "abc")));
        assertThrows(IllegalArgumentException.class,
                () -> CollectorApiServer.configFrom(Map.of("COLLECTOR_RETENTION_DAYS", "1.5")));
    }

    @Test
    void feedItemJsonEscapesEverything() {
        var item = new FeedItem(CollectorSource.WORDPRESS, "id\\1", "a\"b\\c\b\f\n\r\t\u0001fim",
                URI.create("https://example.org/"), Instant.parse("2026-11-05T00:00:00Z"),
                Instant.parse("2026-11-06T00:00:00Z"));
        var outro = new FeedItem(CollectorSource.WORDPRESS, "id2", "t",
                URI.create("https://example.org/2"), null, Instant.parse("2026-11-06T00:00:00Z"));
        String json = FeedItemJson.encode(List.of(item, outro));
        assertTrue(json.contains("\\\"b\\\\c\\b\\f\\n\\r\\t\\u0001fim"));
        assertTrue(json.contains("\"publishedAt\":\"2026-11-05T00:00:00Z\""));
        assertTrue(json.contains("},{"));
    }

    @Test
    void cliRunAllSourcesAndErrors() {
        var out = new ByteArrayOutputStream();
        var err = new ByteArrayOutputStream();
        var service = wordpressService();
        assertEquals(2, CollectorCli.run(new String[]{}, service, ps(out), ps(err)));
        assertTrue(err.toString(StandardCharsets.UTF_8).contains("Usage:"));
        assertEquals(0, CollectorCli.run(new String[]{"wordpress", "cidade"}, service, ps(out), ps(err)));
        assertTrue(out.toString(StandardCharsets.UTF_8).contains("\"source\":\"WORDPRESS\""));
        // fontes sem coletor injetado (null) -> erro 1; issuu -> desabilitada; desconhecida -> erro
        for (String fonte : List.of("google-news", "mastodon", "lemmy", "dev-to", "hacker-news",
                "stack-exchange", "github", "tabnews", "wikipedia", "gitlab", "lobsters", "issuu", "nope")) {
            assertEquals(1, CollectorCli.run(new String[]{fonte, "x"}, service, ps(out), ps(err)), fonte);
        }
        assertEquals(1, CollectorCli.run(new String[]{"WORDPRESS"}, service, ps(out), ps(err)));
    }

    private static PrintStream ps(ByteArrayOutputStream out) {
        return new PrintStream(out, true, StandardCharsets.UTF_8);
    }

    @Test
    void schedulerTickSuccessFailureAndSafely() throws Exception {
        var store = new CollectorStateStore(dir.resolve("sched.json"));
        var secret = new SecretBox(new byte[32]);
        var feed = store.createFeed(CollectorSource.WORDPRESS, secret.encrypt("cidade"), 3600,
                Instant.now().minusSeconds(60));
        var scheduler = new CollectorScheduler(wordpressService(), store, secret, 30);
        scheduler.tick();
        assertEquals("SUCCEEDED", store.feeds().getFirst().lastStatus());
        assertEquals(1, store.items(null, 10).size());
        // falha: input inválido para wordpress (só símbolos)
        store.completeFeed(feed.id(), Instant.now().minusSeconds(1), "SUCCEEDED");
        var storeFalha = new CollectorStateStore(dir.resolve("sched2.json"));
        storeFalha.createFeed(CollectorSource.WORDPRESS, secret.encrypt("!!!"), 3600,
                Instant.now().minusSeconds(60));
        new CollectorScheduler(wordpressService(), storeFalha, secret, 30).tick();
        assertEquals("FAILED", storeFalha.feeds().getFirst().lastStatus());
        // tickSafely engole RuntimeException do store
        var storeQuebrado = new CollectorStateStore(dir.resolve("sched3.json"));
        storeQuebrado.createFeed(CollectorSource.WORDPRESS, secret.encrypt("cidade"), 3600,
                Instant.now().minusSeconds(60));
        storeQuebrado.mover = (from, to, atomic) -> { throw new java.io.IOException("disco"); };
        var schedulerQuebrado = new CollectorScheduler(wordpressService(), storeQuebrado, secret, 30);
        assertDoesNotThrow(schedulerQuebrado::tickSafely);
        scheduler.tickSafely();
        scheduler.start();
        scheduler.close();
        schedulerQuebrado.close();
    }

    @Test
    void stateStoreLoadPersistAndFallbacks() throws Exception {
        Path file = dir.resolve("store.json");
        var store = new CollectorStateStore(file);
        var comData = new FeedItem(CollectorSource.WORDPRESS, "1", "t1", URI.create("https://e.org/1"),
                Instant.parse("2026-11-01T00:00:00Z"), Instant.now());
        var semData = new FeedItem(CollectorSource.WORDPRESS, "2", "t2", URI.create("https://e.org/2"),
                null, Instant.now());
        store.addItems(List.of(comData, semData, comData));
        assertEquals(2, store.items(null, 10).size());
        assertEquals(2, store.items(CollectorSource.WORDPRESS, 10).size());
        assertEquals(0, store.items(CollectorSource.GITHUB, 10).size());
        var feed = store.createFeed(CollectorSource.GITHUB, "enc", 600, Instant.now().plusSeconds(600));
        assertTrue(store.dueFeeds(Instant.now()).isEmpty());
        assertEquals(1, store.dueFeeds(Instant.now().plusSeconds(601)).size());
        store.completeFeed("inexistente", Instant.now(), "X");
        store.completeFeed(feed.id(), Instant.now(), "SUCCEEDED");
        assertEquals("SUCCEEDED", store.feeds().getFirst().lastStatus());
        assertFalse(store.deleteFeed("inexistente"));
        // reload do disco (publishedAt presente e nulo)
        var recarregado = new CollectorStateStore(file);
        assertEquals(2, recarregado.items(null, 10).size());
        assertEquals(1, recarregado.feeds().size());
        // arquivo sem publishedAt e sem lastStatus
        Path manual = dir.resolve("manual.json");
        Files.writeString(manual, """
                {"items":[{"source":"GITHUB","sourceId":"9","title":"t","link":"https://e.org/9",
                "retrievedAt":"2026-11-01T00:00:00Z"}],
                "feeds":[{"id":"f1","source":"GITHUB","encryptedInput":"e","intervalSeconds":60,
                "nextRunAt":"2026-11-01T00:00:00Z","enabled":false}]}""");
        var manualStore = new CollectorStateStore(manual);
        assertNull(manualStore.items(null, 10).getFirst().publishedAt());
        assertEquals("NEVER_RUN", manualStore.feeds().getFirst().lastStatus());
        assertTrue(manualStore.dueFeeds(Instant.now().plusSeconds(99999)).isEmpty());
        // arquivo inválido
        Path invalido = dir.resolve("invalido.json");
        Files.writeString(invalido, "{oops");
        assertThrows(IllegalStateException.class, () -> new CollectorStateStore(invalido));
        // deleteExpired com e sem remoção
        assertEquals(0, store.deleteExpired(Instant.now().minusSeconds(99999)));
        assertEquals(2, store.deleteExpired(Instant.now().plusSeconds(99999)));
        // fallback atomic move + permissões não-POSIX
        var storeFallback = new CollectorStateStore(dir.resolve("fallback.json"));
        var moverPadrao = storeFallback.mover;
        storeFallback.mover = (from, to, atomic) -> {
            if (atomic) throw new java.nio.file.AtomicMoveNotSupportedException("a", "b", "sem atomic");
            moverPadrao.move(from, to, atomic);
        };
        storeFallback.permissionSetter = path -> { throw new UnsupportedOperationException("sem posix"); };
        storeFallback.addItems(List.of(comData));
        assertEquals(1, new CollectorStateStore(dir.resolve("fallback.json")).items(null, 10).size());
        // persist falha: pai é arquivo
        Path paiArquivo = dir.resolve("pai");
        Files.writeString(paiArquivo, "x");
        var storeSemPai = new CollectorStateStore(paiArquivo.resolve("filho.json"));
        assertThrows(IllegalStateException.class, () -> storeSemPai.addItems(List.of(comData)));
    }

    @Test
    void secretBoxValidationAndErrors() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> new SecretBox(null));
        assertThrows(IllegalArgumentException.class, () -> new SecretBox(new byte[16]));
        assertThrows(IllegalArgumentException.class, () -> SecretBox.fromEnvironment(null));
        assertThrows(IllegalArgumentException.class, () -> SecretBox.fromEnvironment("xyz"));
        var box = SecretBox.fromEnvironment("ab".repeat(32));
        String cifrado = box.encrypt("segredo");
        assertEquals("segredo", box.decrypt(cifrado));
        assertThrows(IllegalStateException.class, () -> box.decrypt("!!!nao-base64!!!"));
        assertThrows(IllegalStateException.class,
                () -> box.decrypt(java.util.Base64.getEncoder().encodeToString(new byte[5])));
        byte[] adulterado = java.util.Base64.getDecoder().decode(cifrado);
        adulterado[adulterado.length - 1] ^= 1;
        assertThrows(IllegalStateException.class,
                () -> box.decrypt(java.util.Base64.getEncoder().encodeToString(adulterado)));
        // encrypt com falha criptográfica (seam)
        var boxQuebrado = new SecretBox(new byte[32]) {
            @Override public javax.crypto.Cipher cipher(int mode, byte[] nonce)
                    throws java.security.GeneralSecurityException {
                throw new java.security.GeneralSecurityException("sem cipher");
            }
        };
        assertThrows(IllegalStateException.class, () -> boxQuebrado.encrypt("x"));
        assertThrows(IllegalStateException.class, () -> boxQuebrado.decrypt(cifrado));
    }
}
