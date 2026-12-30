package dev.henrique.collector;

import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CollectorPortTest {
    @ParameterizedTest
    @ValueSource(strings = {"-1", "65536"})
    void rejectsPortOutOfRange(String port) {
        assertThrows(IllegalArgumentException.class, () -> CollectorApiServer.startFromEnvironment(Map.of(
                "COLLECTOR_PORT", port, "COLLECTOR_API_KEY", "k".repeat(32),
                "COLLECTOR_SECRET_KEY", "a".repeat(64))));
    }
}
