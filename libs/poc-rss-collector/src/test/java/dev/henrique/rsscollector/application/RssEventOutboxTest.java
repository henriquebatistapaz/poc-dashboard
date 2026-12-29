package dev.henrique.rsscollector.application;

import dev.henrique.rsscollector.domain.FeedItem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RssEventOutboxTest {
    @TempDir Path folder;

    @Test
    void keepsTheSameEventUntilKafkaConfirmsAndDeduplicatesAcrossRestarts() throws Exception {
        @SuppressWarnings("unchecked")
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        var json = new JsonMapper();
        String db = folder.resolve("events.db").toString();
        var original = new RssEventOutbox(kafka, json, db, "collector.items", "Recife");
        var item = new FeedItem("https://example.com/feed?token=secret", "article-1", "Title",
                URI.create("https://example.com/article"), Instant.EPOCH);
        original.record(List.of(item, item), Instant.EPOCH);
        when(kafka.send(eq("collector.items"), anyString(), anyString()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("Kafka unavailable")));
        assertThatThrownBy(original::publishPending).hasCauseInstanceOf(IllegalStateException.class);

        var restarted = new RssEventOutbox(kafka, json, db, "collector.items", "Recife");
        when(kafka.send(eq("collector.items"), anyString(), anyString())).thenReturn(CompletableFuture.completedFuture(null));
        restarted.record(List.of(item), Instant.EPOCH.plusSeconds(10));
        restarted.publishPending();
        restarted.record(List.of(item), Instant.EPOCH.plusSeconds(20));
        restarted.publishPending();

        var envelope = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(kafka, times(2)).send(eq("collector.items"), anyString(), envelope.capture());
        assertThat(envelope.getAllValues().get(0)).isEqualTo(envelope.getValue()).doesNotContain("secret");
        assertThat(json.readTree(envelope.getValue()).at("/payload/location/query").asText()).isEqualTo("Recife");
    }
}
