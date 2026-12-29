package dev.henrique.collector.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.henrique.collector.feed.FeedItem;
import dev.henrique.collector.source.CollectorSource;
import java.io.IOException;
import java.net.URI;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class CollectorStateStore {
    private final Path file;
    private final boolean eventsEnabled;
    private final List<PendingEvent> pending = new ArrayList<>();
    private final ObjectMapper mapper = new ObjectMapper();
    private final List<FeedItem> items = new ArrayList<>();
    private final List<ScheduledFeed> feeds = new ArrayList<>();
    // Seam de teste para falhas de movimentação atômica/persistência.
    Mover mover = Files::move;

    @FunctionalInterface
    interface Mover {
        Path move(Path source, Path target, StandardCopyOption... options) throws IOException;
    }

    @FunctionalInterface
    interface PosixSetter {
        void set(Path path, Set<PosixFilePermission> permissions) throws IOException;
    }

    public CollectorStateStore(Path file) {
        this(file, false);
    }

    public CollectorStateStore(Path file, boolean eventsEnabled) {
        this.file = file.toAbsolutePath().normalize();
        this.eventsEnabled = eventsEnabled;
        load();
    }

    public synchronized void addItems(List<FeedItem> newItems) {
        Set<String> known = new java.util.HashSet<>();
        for (FeedItem item : items) known.add(identity(item));
        List<FeedItem> added = newItems.stream().filter(item -> known.add(identity(item))).toList();
        List<PendingEvent> events = eventsEnabled ? added.stream().map(this::event).toList() : List.of();
        items.addAll(added);
        pending.addAll(events);
        try {
            persist();
        } catch (RuntimeException failure) {
            items.subList(items.size() - added.size(), items.size()).clear();
            pending.subList(pending.size() - events.size(), pending.size()).clear();
            throw failure;
        }
    }

    synchronized List<PendingEvent> pendingEvents() {
        return pending.stream().limit(50).toList();
    }

    synchronized void markPublished(PendingEvent event) {
        int index = pending.indexOf(event);
        if (index < 0) return;
        pending.remove(index);
        try {
            persist();
        } catch (RuntimeException failure) {
            pending.add(index, event);
            throw failure;
        }
    }

    private PendingEvent event(FeedItem item) {
        String key = item.source().name() + ":" + item.sourceId();
        ObjectNode envelope = mapper.createObjectNode();
        envelope.put("eventId", UUID.randomUUID().toString());
        envelope.put("eventType", "item.collected");
        envelope.put("schemaVersion", "1");
        envelope.put("source", "poc-collector");
        envelope.put("correlationId", key);
        envelope.put("occurredAt", item.retrievedAt().toString());
        ObjectNode payload = envelope.putObject("payload");
        payload.put("source", item.source().name());
        payload.put("externalId", item.sourceId());
        payload.put("title", item.title());
        payload.put("url", item.link().toString());
        payload.put("collectedAt", item.retrievedAt().toString());
        return new PendingEvent(key, envelope.toString());
    }

    record PendingEvent(String key, String envelope) { }

    public synchronized List<FeedItem> items(CollectorSource source, int limit) {
        return items.stream()
                .filter(item -> source == null || item.source() == source)
                .sorted(Comparator.comparing(FeedItem::retrievedAt).reversed())
                .limit(limit)
                .toList();
    }

    public synchronized int deleteExpired(Instant cutoff) {
        int before = items.size();
        items.removeIf(item -> item.retrievedAt().isBefore(cutoff));
        int removed = before - items.size();
        if (removed > 0) persist();
        return removed;
    }

    public synchronized ScheduledFeed createFeed(CollectorSource source, String encryptedInput,
                                                   long intervalSeconds, Instant nextRunAt) {
        ScheduledFeed feed = new ScheduledFeed(UUID.randomUUID().toString(), source, encryptedInput,
                intervalSeconds, nextRunAt, true, "NEVER_RUN");
        feeds.add(feed);
        persist();
        return feed;
    }

    public synchronized List<ScheduledFeed> feeds() {
        return List.copyOf(feeds);
    }

    public synchronized List<ScheduledFeed> dueFeeds(Instant now) {
        return feeds.stream().filter(ScheduledFeed::enabled)
                .filter(feed -> !feed.nextRunAt().isAfter(now)).toList();
    }

    public synchronized void completeFeed(String id, Instant nextRunAt, String status) {
        for (int i = 0; i < feeds.size(); i++) {
            ScheduledFeed feed = feeds.get(i);
            if (feed.id().equals(id)) {
                feeds.set(i, new ScheduledFeed(feed.id(), feed.source(), feed.encryptedInput(),
                        feed.intervalSeconds(), nextRunAt, feed.enabled(), status));
                persist();
                return;
            }
        }
    }

    public synchronized boolean deleteFeed(String id) {
        boolean removed = feeds.removeIf(feed -> feed.id().equals(id));
        if (removed) persist();
        return removed;
    }

    private void load() {
        if (!Files.exists(file)) return;
        try {
            JsonNode root = mapper.readTree(file.toFile());
            for (JsonNode node : root.path("items")) {
                JsonNode published = node.get("publishedAt");
                items.add(new FeedItem(
                        CollectorSource.valueOf(node.path("source").asText()),
                        node.path("sourceId").asText(),
                        node.path("title").asText(),
                        URI.create(node.path("link").asText()),
                        published == null || published.isNull() ? null : Instant.parse(published.asText()),
                        Instant.parse(node.path("retrievedAt").asText())));
            }
            for (JsonNode node : root.path("outbox")) {
                pending.add(new PendingEvent(node.path("key").asText(), node.path("envelope").asText()));
            }
            for (JsonNode node : root.path("feeds")) {
                feeds.add(new ScheduledFeed(
                        node.path("id").asText(), CollectorSource.valueOf(node.path("source").asText()),
                        node.path("encryptedInput").asText(), node.path("intervalSeconds").asLong(),
                        Instant.parse(node.path("nextRunAt").asText()), node.path("enabled").asBoolean(),
                        node.path("lastStatus").asText("NEVER_RUN")));
            }
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("Collector data file is invalid; refusing to overwrite it.");
        }
    }

    private void persist() {
        ObjectNode root = mapper.createObjectNode();
        ArrayNode itemArray = root.putArray("items");
        for (FeedItem item : items) {
            ObjectNode node = itemArray.addObject();
            node.put("source", item.source().name());
            node.put("sourceId", item.sourceId());
            node.put("title", item.title());
            node.put("link", item.link().toString());
            if (item.publishedAt() == null) node.putNull("publishedAt");
            else node.put("publishedAt", item.publishedAt().toString());
            node.put("retrievedAt", item.retrievedAt().toString());
        }
        ArrayNode feedArray = root.putArray("feeds");
        for (ScheduledFeed feed : feeds) {
            ObjectNode node = feedArray.addObject();
            node.put("id", feed.id());
            node.put("source", feed.source().name());
            node.put("encryptedInput", feed.encryptedInput());
            node.put("intervalSeconds", feed.intervalSeconds());
            node.put("nextRunAt", feed.nextRunAt().toString());
            node.put("enabled", feed.enabled());
            node.put("lastStatus", feed.lastStatus());
        }
        ArrayNode outbox = root.putArray("outbox");
        for (PendingEvent event : pending) {
            outbox.addObject().put("key", event.key()).put("envelope", event.envelope());
        }
        Path parent = file.getParent();
        Path temporary = null;
        try {
            Files.createDirectories(parent);
            temporary = Files.createTempFile(parent, file.getFileName().toString(), ".tmp");
            restrictPermissions(temporary);
            mapper.writeValue(temporary.toFile(), root);
            try {
                mover.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                mover.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new IllegalStateException("Unable to save collector data.", e);
        } finally {
            if (temporary != null) {
                try { Files.deleteIfExists(temporary); } catch (IOException ignored) { }
            }
        }
    }

    static void restrictPermissions(Path path) throws IOException {
        restrictPermissions(path, Files::setPosixFilePermissions);
    }

    static void restrictPermissions(Path path, PosixSetter setter) throws IOException {
        try {
            setter.set(path, EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
        } catch (UnsupportedOperationException ignored) {
            path.toFile().setReadable(false, false);
            path.toFile().setWritable(false, false);
            path.toFile().setReadable(true, true);
            path.toFile().setWritable(true, true);
        }
    }

    private static String identity(FeedItem item) {
        return item.source().name() + "\u0000" + item.sourceId();
    }
}
