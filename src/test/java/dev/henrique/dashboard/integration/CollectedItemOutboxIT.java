package dev.henrique.dashboard.integration;

import dev.henrique.collectorrunner.integration.CollectedItemInput;
import dev.henrique.collectorrunner.integration.CollectedItemWriter;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Testcontainers
class CollectedItemOutboxIT {
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18-alpine");

    @Test
    void createsOutboxOnlyForNewItemsAndKeepsItUntilPublicationSucceeds() throws Exception {
        var dataSource = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V1__create_collected_item.sql"),
                new ClassPathResource("db/migration/V7__create_collected_item_outbox.sql")).execute(dataSource);
        var db = new JdbcTemplate(dataSource);
        @SuppressWarnings("unchecked")
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        var json = new JsonMapper();
        var events = new CollectedItemOutbox(db, kafka, json, "collector.items", "Recife");
        var writer = new CollectedItemWriter(dataSource, Clock.systemUTC(), events::record);
        var item = new CollectedItemInput("rss", "item-1", "Title", "https://example.com/item", null);

        assertThat(writer.write(List.of(item, item)).inserted()).isEqualTo(1);
        String original = db.queryForObject("SELECT envelope FROM collected_item_outbox", String.class);
        assertThat(json.readTree(original).at("/payload/location/query").asText()).isEqualTo("Recife");
        when(kafka.send(eq("collector.items"), anyString(), eq(original)))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("Kafka unavailable")));
        assertThatThrownBy(events::publishPending).hasCauseInstanceOf(IllegalStateException.class);
        assertThat(db.queryForObject("SELECT envelope FROM collected_item_outbox", String.class)).isEqualTo(original);
        when(kafka.send(eq("collector.items"), anyString(), eq(original))).thenReturn(CompletableFuture.completedFuture(null));
        events.publishPending();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM collected_item_outbox", Integer.class)).isZero();
    }
}
