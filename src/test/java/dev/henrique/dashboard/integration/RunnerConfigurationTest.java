package dev.henrique.dashboard.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.util.Optional;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;

class RunnerConfigurationTest {
    @Test
    void criaOGravadorComESemOutbox() {
        var configuration = new RunnerConfiguration();
        var dataSource = mock(DataSource.class);
        assertThat(configuration.collectedItemWriter(dataSource, Optional.of(mock(CollectedItemOutbox.class)))).isNotNull();
        assertThat(configuration.collectedItemWriter(dataSource, Optional.empty())).isNotNull();
    }
}
