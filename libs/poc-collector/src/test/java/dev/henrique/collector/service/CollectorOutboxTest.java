package dev.henrique.collector.service;

import dev.henrique.collector.feed.FeedItem;
import dev.henrique.collector.source.CollectorSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CollectorOutboxTest {
    @TempDir Path directory;

    @Test
    void atomicallyStoresNewItemsAndPreservesPendingEnvelopeAcrossRestart() {
        Path path = directory.resolve("collector.json");
        var item = new FeedItem(CollectorSource.GOOGLE_NEWS, "1", "Title",
                URI.create("https://example.org/a"), null, Instant.EPOCH);
        var store = new CollectorStateStore(path, true);
        store.addItems(List.of(item, item));
        assertEquals(1, store.pendingEvents().size());
        var pending = store.pendingEvents().getFirst();

        var restarted = new CollectorStateStore(path, true);
        assertEquals(List.of(item), restarted.items(null, 10));
        assertEquals(List.of(pending), restarted.pendingEvents());
        restarted.addItems(List.of(item));
        assertEquals(List.of(pending), restarted.pendingEvents());
        restarted.markPublished(pending);
        assertTrue(new CollectorStateStore(path, true).pendingEvents().isEmpty());
    }
}
