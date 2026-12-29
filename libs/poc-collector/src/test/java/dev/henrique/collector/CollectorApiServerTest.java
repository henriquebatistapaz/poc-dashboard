package dev.henrique.collector;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.henrique.collector.service.CollectorStateStore;
import dev.henrique.collector.service.SecretBox;
import dev.henrique.collector.source.CollectorService;
import dev.henrique.collector.source.SourceRegistry;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CollectorApiServerTest {
    private static final String API_KEY = "test-api-key-that-is-longer-than-32-bytes";
    private static final byte[] ENCRYPTION_KEY = new byte[32];

    @TempDir
    Path temporaryDirectory;

    @Test
    void exposesOpenApiAndProtectsAndManagesScheduledFeeds() throws Exception {
        var registry = new SourceRegistry();
        var collector = new CollectorService(registry, null, null);
        var store = new CollectorStateStore(temporaryDirectory.resolve("collector.json"));
        var secretBox = new SecretBox(ENCRYPTION_KEY);
        try (var api = new CollectorApiServer(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0),
                collector, store, secretBox, API_KEY, 30)) {
            api.start();
            assertTrue(api.address().getPort() > 0);

            // Handler exercitado em processo (FakeExchange), sem TCP: mesmas
            // rotas/status/corpos das chamadas localhost anteriores.
            FakeExchange health = FakeExchange.call(api, "GET", "/health", null, null);
            assertEquals(200, health.status);
            assertTrue(new ObjectMapper().readTree(health.bodyText()).path("status").asText().equals("UP"));
            assertEquals("application/json; charset=utf-8",
                    health.getResponseHeaders().getFirst("Content-Type"));
            assertEquals("no-store", health.getResponseHeaders().getFirst("Cache-Control"));

            FakeExchange openapi = FakeExchange.call(api, "GET", "/openapi.json", null, null);
            assertEquals(200, openapi.status);
            assertTrue(new ObjectMapper().readTree(openapi.bodyText()).path("paths").has("/v1/feeds"));

            FakeExchange unauthorized = FakeExchange.call(api, "GET", "/v1/sources", null, null);
            assertEquals(401, unauthorized.status);

            FakeExchange sources = authorized(api, "/v1/sources", "GET", null);
            assertEquals(200, sources.status);
            assertTrue(sources.bodyText().contains("\"source\":\"ISSUU\",\"status\":\"UNAVAILABLE\""));

            FakeExchange created = authorized(api, "/v1/feeds", "POST",
                    "{\"source\":\"WORDPRESS\",\"input\":\"https://example.org/feed/\",\"intervalSeconds\":3600}");
            assertEquals(201, created.status);
            String id = new ObjectMapper().readTree(created.bodyText()).path("id").asText();
            assertFalse(id.isBlank());
            assertTrue(store.feeds().getFirst().encryptedInput().contains("https://") == false);

            FakeExchange scheduled = authorized(api, "/v1/feeds", "GET", null);
            assertEquals(200, scheduled.status);
            assertTrue(scheduled.bodyText().contains(id));

            FakeExchange deleted = authorized(api, "/v1/feeds/" + id, "DELETE", null);
            assertEquals(204, deleted.status);
            assertEquals(-1, deleted.responseLength);
            assertTrue(store.feeds().isEmpty());

            FakeExchange disabledIssuu = authorized(api, "/v1/feeds", "POST",
                    "{\"source\":\"ISSUU\",\"input\":\"https://example.org/feed/\"}");
            assertEquals(422, disabledIssuu.status);
        }
    }

    private static FakeExchange authorized(CollectorApiServer api, String path, String method, String body)
            throws Exception {
        return FakeExchange.call(api, method, path, "Bearer " + API_KEY, body);
    }
}
