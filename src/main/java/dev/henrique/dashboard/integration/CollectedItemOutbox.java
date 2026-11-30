package dev.henrique.dashboard.integration;

import dev.henrique.collectorrunner.integration.CollectedItemInput;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Component
@ConditionalOnProperty(name = "dashboard.events.enabled", havingValue = "true")
public class CollectedItemOutbox {
    private final JdbcTemplate database;
    private final KafkaTemplate<String, String> kafka;
    private final JsonMapper json;
    private final String topic;
    private final String rssLocation;

    public CollectedItemOutbox(JdbcTemplate database, KafkaTemplate<String, String> kafka, JsonMapper json,
            @Value("${dashboard.events.topic}") String topic,
            @Value("${dashboard.events.rss-location}") String rssLocation) {
        this.database = database;
        this.kafka = kafka;
        this.json = json;
        this.topic = topic;
        this.rssLocation = rssLocation.strip();
        if (this.rssLocation.codePointCount(0, this.rssLocation.length()) > 256) {
            throw new IllegalArgumentException("RSS location exceeds 256 characters");
        }
    }

    void record(Connection connection, CollectedItemInput item, Instant collectedAt) throws SQLException {
        String id = UUID.randomUUID().toString();
        String key = item.source() + ":" + item.externalId();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("source", item.source());
        payload.put("externalId", item.externalId());
        payload.put("title", item.title());
        payload.put("url", item.link());
        payload.put("collectedAt", collectedAt.toString());
        if ("RSS".equalsIgnoreCase(item.source()) && !rssLocation.isBlank()) {
            payload.put("location", Map.of("query", rssLocation));
        }
        String envelope = json.writeValueAsString(Map.of(
                "eventId", id, "eventType", "item.collected", "schemaVersion", "1",
                "source", "poc-dashboard", "correlationId", key,
                "occurredAt", collectedAt.toString(), "payload", payload));
        try (var sql = connection.prepareStatement("""
                INSERT INTO collected_item_outbox(event_id, event_key, envelope) VALUES (?, ?, ?)
                """)) {
            sql.setString(1, id);
            sql.setString(2, key);
            sql.setString(3, envelope);
            sql.executeUpdate();
        }
    }

    @Scheduled(fixedDelayString = "${dashboard.events.poll-ms:2000}")
    public void publishPending() throws Exception {
        var pending = database.query("""
                SELECT event_id, event_key, envelope
                FROM collected_item_outbox ORDER BY sequence LIMIT 50
                """, (row, unused) -> new PendingEvent(row.getString(1), row.getString(2), row.getString(3)));
        for (var event : pending) {
            kafka.send(topic, event.key(), event.envelope()).get(20, TimeUnit.SECONDS);
            database.update("DELETE FROM collected_item_outbox WHERE event_id = ?", event.id());
        }
    }

    private record PendingEvent(String id, String key, String envelope) { }
}
