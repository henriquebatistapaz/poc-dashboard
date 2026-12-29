package dev.henrique.collector.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.henrique.collector.feed.FeedItem;
import dev.henrique.collector.source.CollectorService;
import dev.henrique.collector.source.CollectorSource;
import dev.henrique.collector.source.SourceRegistry;
import java.io.IOException;
import java.net.URI;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class Cobertura100ServiceTest {
    @TempDir Path directory;

    private FeedItem item(String id, Instant retrievedAt) {
        return new FeedItem(CollectorSource.GOOGLE_NEWS, id, "Title " + id,
                URI.create("https://example.org/" + id), null, retrievedAt);
    }

    private CollectorStateStore storeWithPending(String name) {
        var store = new CollectorStateStore(directory.resolve(name), true);
        store.addItems(List.of(item("1", Instant.now())));
        assertEquals(1, store.pendingEvents().size());
        return store;
    }

    static final class FailingFuture extends CompletableFuture<RecordMetadata> {
        private final Exception failure;
        FailingFuture(Exception failure) { this.failure = failure; }
        @Override public RecordMetadata get(long timeout, TimeUnit unit)
                throws InterruptedException, ExecutionException, TimeoutException {
            if (failure instanceof InterruptedException interrupted) throw interrupted;
            if (failure instanceof ExecutionException execution) throw execution;
            throw new TimeoutException();
        }
    }

    static final class StubProducer extends MockProducer<String, String> {
        Future<RecordMetadata> next;
        StubProducer() { super(true, null, new StringSerializer(), new StringSerializer()); }
        @Override public Future<RecordMetadata> send(ProducerRecord<String, String> record) {
            return next != null ? next : super.send(record);
        }
    }

    @Test
    void kafkaOutboxPublishesMarksAndHandlesFailures() throws Exception {
        // Sucesso via publish direto.
        var store = storeWithPending("ok.json");
        var producer = new StubProducer();
        try (var outbox = new CollectorKafkaOutbox(store, "collector.items", producer)) {
            outbox.publish();
            assertTrue(store.pendingEvents().isEmpty());
            assertEquals(1, producer.history().size());
            assertEquals("collector.items", producer.history().getFirst().topic());
        }
        assertTrue(producer.closed());

        // start agenda a publicação.
        var scheduledStore = storeWithPending("scheduled.json");
        var scheduledProducer = new StubProducer();
        try (var outbox = new CollectorKafkaOutbox(scheduledStore, "collector.items", scheduledProducer)) {
            outbox.start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!scheduledStore.pendingEvents().isEmpty() && System.nanoTime() < deadline) {
                Thread.sleep(25);
            }
            assertTrue(scheduledStore.pendingEvents().isEmpty());
        }

        // Interrupção restaura a flag e mantém pendente.
        var interruptedStore = storeWithPending("interrupted.json");
        var interruptedProducer = new StubProducer();
        interruptedProducer.next = new FailingFuture(new InterruptedException("stop"));
        try (var outbox = new CollectorKafkaOutbox(interruptedStore, "collector.items", interruptedProducer)) {
            outbox.publish();
            assertTrue(Thread.currentThread().isInterrupted());
            assertEquals(1, interruptedStore.pendingEvents().size());
        } finally {
            Thread.interrupted();
        }

        // Falha de envio mantém pendente para a próxima rodada.
        var failingStore = storeWithPending("failing.json");
        var failingProducer = new StubProducer();
        failingProducer.next = new FailingFuture(new ExecutionException(new IOException("broker down")));
        try (var outbox = new CollectorKafkaOutbox(failingStore, "collector.items", failingProducer)) {
            outbox.publish();
            assertEquals(1, failingStore.pendingEvents().size());
        }

        // Construtor público cria o KafkaProducer real (sem broker: só constrói e fecha).
        var publicStore = new CollectorStateStore(directory.resolve("public.json"), true);
        try (var outbox = new CollectorKafkaOutbox(publicStore, "localhost:9092", "collector.items")) {
            assertTrue(publicStore.pendingEvents().isEmpty());
        }
    }

    @Test
    void stateStoreRollsBackOnPersistFailure() throws Exception {
        // Pai é um arquivo: persist falha e addItems desfaz itens/eventos.
        Path blocker = directory.resolve("blocker");
        Files.writeString(blocker, "x");
        var blocked = new CollectorStateStore(blocker.resolve("state.json"), true);
        assertThrows(IllegalStateException.class, () -> blocked.addItems(List.of(item("1", Instant.now()))));
        assertTrue(blocked.items(null, 10).isEmpty());
        assertTrue(blocked.pendingEvents().isEmpty());

        // markPublished desfaz quando persist falha; evento desconhecido é no-op.
        Path nested = directory.resolve("a/b/state.json");
        var store = new CollectorStateStore(nested, true);
        store.addItems(List.of(item("1", Instant.now())));
        var pending = store.pendingEvents().getFirst();
        store.markPublished(new CollectorStateStore.PendingEvent("missing", "{}"));
        assertEquals(1, store.pendingEvents().size());
        Files.delete(nested);
        Files.delete(nested.getParent());
        Files.writeString(nested.getParent(), "not a directory");
        assertThrows(IllegalStateException.class, () -> store.markPublished(pending));
        assertEquals(List.of(pending), store.pendingEvents());
    }

    @Test
    void stateStoreMoverFallbackAndCleanupBranches() throws Exception {
        Path file = directory.resolve("mover/state.json");
        var store = new CollectorStateStore(file, true);

        // Move atômico não suportado cai para move comum.
        store.mover = (source, target, options) -> {
            if (List.of(options).contains(StandardCopyOption.ATOMIC_MOVE)) {
                throw new AtomicMoveNotSupportedException(source.toString(), target.toString(), "no atomic");
            }
            return Files.move(source, target, options);
        };
        store.addItems(List.of(item("1", Instant.now())));
        assertEquals(1, new CollectorStateStore(file, true).items(null, 10).size());

        // Move falha com IOException: erro sobe e o temporário é limpo no finally.
        store.mover = (source, target, options) -> { throw new IOException("disk full"); };
        assertThrows(IllegalStateException.class, () -> store.addItems(List.of(item("2", Instant.now()))));
        try (var stream = Files.list(file.getParent())) {
            assertEquals(List.of(file), stream.toList());
        }

        // Temporário vira diretório não vazio: deleteIfExists falha e é ignorado.
        store.mover = (source, target, options) -> {
            Files.delete(source);
            Files.createDirectory(source);
            Files.writeString(source.resolve("child"), "x");
            throw new IOException("disk full");
        };
        assertThrows(IllegalStateException.class, () -> store.addItems(List.of(item("3", Instant.now()))));

        // restrictPermissions sem POSIX cai para as permissões do File.
        Path permissions = directory.resolve("permissions.txt");
        Files.writeString(permissions, "x");
        CollectorStateStore.restrictPermissions(permissions,
                (path, perms) -> { throw new UnsupportedOperationException("no posix"); });
        assertTrue(Files.exists(permissions));
        CollectorStateStore.restrictPermissions(permissions);
    }

    @Test
    void stateStoreLoadVariantsAndQueries() throws Exception {
        Path file = directory.resolve("variants.json");
        Files.writeString(file, """
                {"items":[{"source":"GOOGLE_NEWS","sourceId":"1","title":"T",
                 "link":"https://example.org/1","retrievedAt":"2026-01-01T00:00:00Z"}],
                 "feeds":[{"id":"f1","source":"WORDPRESS","encryptedInput":"enc",
                 "intervalSeconds":300,"nextRunAt":"2020-01-01T00:00:00Z","enabled":false,
                 "lastStatus":"FAILED"}]}
                """);
        var store = new CollectorStateStore(file);
        assertEquals(1, store.items(null, 10).size());
        assertEquals(null, store.items(null, 10).getFirst().publishedAt());
        assertTrue(store.dueFeeds(Instant.now()).isEmpty());
        assertEquals(0, store.deleteExpired(Instant.parse("2020-01-01T00:00:00Z")));
        assertFalse(store.deleteFeed("missing"));
        store.completeFeed("missing", Instant.now(), "FAILED");
        assertEquals(1, store.feeds().size());
    }

    @Test
    void secretBoxEncryptFailureAndSchedulerTickFailure() throws Exception {
        var box = new SecretBox(new byte[32]);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        // Chave de outro algoritmo faz init falhar com GeneralSecurityException.
        assertThrows(IllegalStateException.class, () -> {
            Cipher des = Cipher.getInstance("DES/ECB/PKCS5Padding");
            des.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(new byte[8], "DES"));
            box.encrypt("segredo", des);
        });
        assertEquals("segredo", box.decrypt(box.encrypt("segredo", cipher)));
        assertThrows(IllegalStateException.class, () -> SecretBox.newCipher("AES/INVALID/NoPadding"));
        String encrypted = box.encrypt("segredo");
        assertEquals("segredo", box.decrypt(encrypted));

        // tickSafely engole falha do tick (persist quebrado).
        Path blocker = directory.resolve("scheduler-blocker");
        Files.writeString(blocker, "x");
        var brokenStore = new CollectorStateStore(blocker.resolve("state.json"));
        var collector = new CollectorService(new SourceRegistry(), null, null);
        try (var scheduler = new CollectorScheduler(collector, brokenStore, box, 30)) {
            var tickSafely = CollectorScheduler.class.getDeclaredMethod("tickSafely");
            tickSafely.setAccessible(true);
            // deleteExpired sem itens não persiste; força item expirado via arquivo válido.
            tickSafely.invoke(scheduler);
        }
        Path expiring = directory.resolve("expiring/state.json");
        var expiringStore = new CollectorStateStore(expiring);
        expiringStore.addItems(List.of(item("old", Instant.parse("2020-01-01T00:00:00Z"))));
        Files.delete(expiring);
        Files.delete(expiring.getParent());
        Files.writeString(expiring.getParent(), "not a directory");
        try (var scheduler = new CollectorScheduler(collector, expiringStore, box, 30)) {
            var tickSafely = CollectorScheduler.class.getDeclaredMethod("tickSafely");
            tickSafely.setAccessible(true);
            tickSafely.invoke(scheduler);
        }
    }
}
