package dev.henrique.collector.source;

import static org.junit.jupiter.api.Assertions.assertNull;

import java.net.URI;
import org.junit.jupiter.api.Test;

class StackExchangeDateTest {
    @Test
    void ignoresCreationDateOutOfRange() {
        var http = new FakeHttpClient();
        http.response = "{\"items\":[{\"question_id\":1,\"title\":\"T\",\"link\":\"https://e.com/1\","
                + "\"creation_date\":" + Long.MAX_VALUE + "}]}";
        var item = new StackExchangeCollector(http.client(URI.create("http://127.0.0.1:9/stack")))
                .collect("java").getFirst();
        assertNull(item.publishedAt());
    }
}
