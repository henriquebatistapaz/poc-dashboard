package dev.henrique.rsscollector.application;

import dev.henrique.rsscollector.domain.FeedItem;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Component
@EnableScheduling
@ConditionalOnProperty(name = "rss.events.enabled", havingValue = "true")
class RssEventOutbox {
    private final KafkaTemplate<String, String> kafka;
    private final JsonMapper json;
    private final String jdbcUrl;
    private final String topic;
    private final String location;

    RssEventOutbox(KafkaTemplate<String, String> kafka, JsonMapper json,
                   @Value("${rss.events.db-path}") String path, @Value("${rss.events.topic}") String topic,
                   @Value("${rss.events.location}") String location) throws IOException, SQLException {
        this.kafka = kafka;
        this.json = json;
        this.topic = topic;
        this.location = location.strip();
        if (this.location.codePointCount(0, this.location.length()) > 256) {
            throw new IllegalArgumentException("RSS location exceeds 256 characters");
        }
        Path database = Path.of(path).toAbsolutePath().normalize();
        Files.createDirectories(database.getParent());
        jdbcUrl = "jdbc:sqlite:" + database;
        try (var connection = connect(); var sql = connection.createStatement()) {
            sql.execute("""
                    CREATE TABLE IF NOT EXISTS rss_event (
                        event_key TEXT PRIMARY KEY NOT NULL,
                        envelope TEXT
                    )
                    """);
        }
    }

    void record(List<FeedItem> items, Instant collectedAt) throws IOException {
        try (var connection = connect(); var sql = connection.prepareStatement("""
                INSERT INTO rss_event(event_key, envelope) VALUES (?, ?)
                ON CONFLICT(event_key) DO NOTHING
                """)) {
            connection.setAutoCommit(false);
            try {
                for (var item : items) {
                    String key = FeedRegistryService.eventKey(item);
                    sql.setString(1, key);
                    sql.setString(2, envelope(item, key, collectedAt));
                    sql.addBatch();
                }
                sql.executeBatch();
                connection.commit();
            } catch (SQLException | RuntimeException failure) {
                try { connection.rollback(); } catch (SQLException rollback) { failure.addSuppressed(rollback); }
                throw failure;
            }
        } catch (SQLException failure) {
            throw new IOException("Unable to persist collected RSS events", failure);
        }
    }

    private String envelope(FeedItem item, String key, Instant collectedAt) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("source", "RSS");
        payload.put("externalId", key);
        payload.put("title", item.title());
        payload.put("url", item.link().toString());
        payload.put("collectedAt", collectedAt.toString());
        if (!location.isBlank()) payload.put("location", Map.of("query", location));
        return json.writeValueAsString(Map.of(
                "eventId", UUID.randomUUID().toString(), "eventType", "item.collected", "schemaVersion", "1",
                "source", "poc-rss-collector", "correlationId", "rss:" + key,
                "occurredAt", collectedAt.toString(), "payload", payload));
    }

    @Scheduled(fixedDelayString = "${rss.events.poll-ms:2000}")
    public void publishPending() throws Exception {
        List<Pending> pending = new ArrayList<>();
        try (var connection = connect(); var sql = connection.createStatement();
             var rows = sql.executeQuery("SELECT event_key, envelope FROM rss_event WHERE envelope IS NOT NULL ORDER BY rowid LIMIT 50")) {
            while (rows.next()) pending.add(new Pending(rows.getString(1), rows.getString(2)));
        }
        for (var event : pending) {
            kafka.send(topic, "rss:" + event.key(), event.envelope()).get(20, TimeUnit.SECONDS);
            try (var connection = connect(); var sql = connection.prepareStatement(
                    "UPDATE rss_event SET envelope = NULL WHERE event_key = ?")) {
                sql.setString(1, event.key());
                sql.executeUpdate();
            }
        }
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(jdbcUrl + "?busy_timeout=5000");
    }

    private record Pending(String key, String envelope) { }
}
