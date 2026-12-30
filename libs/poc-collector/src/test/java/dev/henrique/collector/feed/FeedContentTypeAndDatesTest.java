package dev.henrique.collector.feed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.henrique.collector.source.CollectorSource;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class FeedContentTypeAndDatesTest {
    @Test
    void acceptsOnlyFeedContentTypes() {
        for (String type : List.of("application/rss+xml", "application/atom+xml", "application/xml", "text/xml",
                "application/xhtml+xml", "text/plain", "Application/Octet-Stream; charset=utf-8")) {
            assertTrue(JdkHttpFeedFetcher.isFeedContentType(type), type);
        }
        assertFalse(JdkHttpFeedFetcher.isFeedContentType("text/html"));
    }

    @Test
    void readsOffsetDateWithoutSeconds() {
        byte[] atom = ("<feed><entry><title>T</title><link href='https://example.com/1'/>"
                + "<updated>2026-01-01T10:00-03:00</updated></entry></feed>").getBytes(StandardCharsets.UTF_8);
        assertEquals(Instant.parse("2026-01-01T13:00:00Z"),
                new RssFeedParser().parse(atom, CollectorSource.values()[0]).getFirst().publishedAt());
    }
}
