package dev.henrique.collector;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.henrique.collector.service.CollectorStateStore;
import dev.henrique.collector.service.SecretBox;
import dev.henrique.collector.source.CollectorService;
import dev.henrique.collector.source.SourceRegistry;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class Cobertura100Test {
    private static final String SECRET =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String API_KEY = "a".repeat(32);

    @TempDir Path directory;

    @Test
    void cliMainExitCodesAndRunMain() {
        AtomicInteger exit = new AtomicInteger(-1);
        var previous = CollectorCli.exitHandler;
        CollectorCli.exitHandler = exit::set;
        try {
            CollectorCli.main(new String[0]);
            assertEquals(2, exit.get());
            CollectorCli.main(new String[]{"desconhecida"});
            assertEquals(1, exit.get());
            CollectorCli.main(new String[]{"issuu"});
            assertEquals(1, exit.get());
        } finally {
            CollectorCli.exitHandler = previous;
        }
        assertEquals(2, CollectorCli.runMain(new String[0]));
        assertEquals(1, CollectorCli.runMain(new String[]{"desconhecida"}));
    }

    @Test
    void apiMainFromSurefireEnvironment() throws Exception {
        // COLLECTOR_* definidos no surefire (pom.xml): main sobe na porta 0 e
        // registra o shutdown hook; o processo de teste encerra a JVM.
        CollectorApiServer.main(new String[0]);
    }

    @Test
    void startFromEnvironmentWithEventsAndFailureCleanup() throws Exception {
        Map<String, String> base = Map.of(
                "COLLECTOR_SECRET_KEY", SECRET,
                "COLLECTOR_API_KEY", API_KEY,
                "COLLECTOR_PORT", "0",
                "COLLECTOR_DATA_FILE", directory.resolve("events.json").toString(),
                "COLLECTOR_EVENTS_ENABLED", "true",
                "KAFKA_BOOTSTRAP_SERVERS", "localhost:9092",
                "COLLECTOR_EVENTS_TOPIC", "collector.items");
        try (var handle = CollectorApiServer.startFromEnvironment(base)) {
            assertTrue(handle != null);
        }

        // Bootstrap inválido: KafkaProducer falha dentro do try e o catch fecha tudo.
        Map<String, String> invalid = new java.util.HashMap<>(base);
        invalid.put("KAFKA_BOOTSTRAP_SERVERS", "://invalido");
        invalid.put("COLLECTOR_DATA_FILE", directory.resolve("invalid.json").toString());
        assertThrows(RuntimeException.class, () -> CollectorApiServer.startFromEnvironment(invalid));

        // Sem eventos: publisher nulo no close.
        Map<String, String> noEvents = new java.util.HashMap<>(base);
        noEvents.put("COLLECTOR_EVENTS_ENABLED", "false");
        noEvents.put("COLLECTOR_DATA_FILE", directory.resolve("no-events.json").toString());
        try (var handle = CollectorApiServer.startFromEnvironment(noEvents)) {
            assertTrue(handle != null);
        }
    }

    @Test
    void handleRemainingBranches() throws Exception {
        var store = new CollectorStateStore(directory.resolve("branches.json"));
        var collector = new CollectorService(new SourceRegistry(), null, null);
        var box = SecretBox.fromEnvironment(SECRET);
        try (var api = new CollectorApiServer(new InetSocketAddress("127.0.0.1", 0),
                collector, store, box, API_KEY, 30)) {
            api.start();
            String auth = "Bearer " + API_KEY;
            assertEquals(404, FakeExchange.call(api, "POST", "/v1/unknown", auth, "{}").status);
            assertEquals(404, FakeExchange.call(api, "PUT", "/v1/feeds", auth, "{}").status);
            assertEquals(400, FakeExchange.call(api, "POST", "/v1/collections", auth, "").status);
            assertEquals(400, FakeExchange.call(api, "POST", "/v1/collections", auth,
                    "{\"source\":\"GOOGLE_NEWS\"}").status);
            assertEquals(200, FakeExchange.call(api, "GET", "/v1/items?", auth, null).status);
            // UNVERIFIED no createFeed via registro mutado por reflexão.
            var registry = new SourceRegistry();
            var field = SourceRegistry.class.getDeclaredField("capabilities");
            field.setAccessible(true);
            @SuppressWarnings("unchecked")
            var capabilities = (java.util.Map<dev.henrique.collector.source.CollectorSource,
                    dev.henrique.collector.source.SourceCapability>) field.get(registry);
            capabilities.put(dev.henrique.collector.source.CollectorSource.GITHUB,
                    new dev.henrique.collector.source.SourceCapability(
                            dev.henrique.collector.source.CollectorSource.GITHUB,
                            dev.henrique.collector.source.CapabilityStatus.UNVERIFIED, "sem prova"));
            var unverifiedCollector = new CollectorService(registry, null, null);
            try (var api2 = new CollectorApiServer(new InetSocketAddress("127.0.0.1", 0),
                    unverifiedCollector, store, box, API_KEY, 30)) {
                api2.start();
                assertEquals(422, FakeExchange.call(api2, "POST", "/v1/feeds", auth,
                        "{\"source\":\"GITHUB\",\"input\":\"java\",\"intervalSeconds\":600}").status);
            }
        }
        CollectorApiServer.closeOutbox(null);
    }

    @Test
    void handleInternalErrorReturns500() throws Exception {
        Path blocker = directory.resolve("blocker");
        Files.writeString(blocker, "x");
        var store = new CollectorStateStore(blocker.resolve("state.json"));
        var collector = new CollectorService(new SourceRegistry(), null, null);
        var box = SecretBox.fromEnvironment(SECRET);
        try (var api = new CollectorApiServer(new InetSocketAddress("127.0.0.1", 0),
                collector, store, box, API_KEY, 30)) {
            api.start();
            FakeExchange created = FakeExchange.call(api, "POST", "/v1/feeds", "Bearer " + API_KEY,
                    "{\"source\":\"GOOGLE_NEWS\",\"input\":\"java\",\"intervalSeconds\":600}");
            assertEquals(500, created.status);
            assertTrue(created.bodyText().contains("internal_error"));
        }
    }
}
