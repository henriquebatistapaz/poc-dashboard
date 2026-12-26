package dev.henrique.collector;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.henrique.collector.service.CollectorStateStore;
import dev.henrique.collector.service.SecretBox;
import dev.henrique.collector.source.CollectorService;
import dev.henrique.collector.source.SourceRegistry;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Sem TCP: chama o handler direto com FakeExchange (mesmas asserções do teste com socket). */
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
        try (var api = new CollectorApiServer(collector, store, secretBox, API_KEY, 30)) {
            FakeExchange health = call(api, "GET", "/health", null, false);
            assertEquals(200, health.status);
            assertTrue(new ObjectMapper().readTree(health.bodyText()).path("status").asText().equals("UP"));

            FakeExchange openapi = call(api, "GET", "/openapi.json", null, false);
            assertEquals(200, openapi.status);
            assertTrue(new ObjectMapper().readTree(openapi.bodyText()).path("paths").has("/v1/feeds"));

            FakeExchange unauthorized = call(api, "GET", "/v1/sources", null, false);
            assertEquals(401, unauthorized.status);

            FakeExchange sources = call(api, "GET", "/v1/sources", null, true);
            assertEquals(200, sources.status);
            assertTrue(sources.bodyText().contains("\"source\":\"ISSUU\",\"status\":\"UNAVAILABLE\""));

            FakeExchange created = call(api, "POST", "/v1/feeds",
                    "{\"source\":\"WORDPRESS\",\"input\":\"https://example.org/feed/\",\"intervalSeconds\":3600}", true);
            assertEquals(201, created.status);
            String id = new ObjectMapper().readTree(created.bodyText()).path("id").asText();
            assertFalse(id.isBlank());
            assertTrue(store.feeds().getFirst().encryptedInput().contains("https://") == false);

            FakeExchange scheduled = call(api, "GET", "/v1/feeds", null, true);
            assertEquals(200, scheduled.status);
            assertTrue(scheduled.bodyText().contains(id));

            FakeExchange deleted = call(api, "DELETE", "/v1/feeds/" + id, null, true);
            assertEquals(204, deleted.status);
            assertTrue(store.feeds().isEmpty());

            FakeExchange disabledIssuu = call(api, "POST", "/v1/feeds",
                    "{\"source\":\"ISSUU\",\"input\":\"https://example.org/feed/\"}", true);
            assertEquals(422, disabledIssuu.status);
        }
    }

    private static FakeExchange call(CollectorApiServer api, String method, String path, String body,
                                     boolean authorized) throws Exception {
        var exchange = new FakeExchange(method, path, body);
        if (authorized) exchange.header("Authorization", "Bearer " + API_KEY);
        api.handle(exchange);
        return exchange;
    }
}
