package dev.henrique.collectorrunner.application;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import dev.henrique.collectorrunner.domain.NormalizedSocialPost;
import dev.henrique.collectorrunner.persistence.SocialPostRepository;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PermalinkSeguroTest {
    private final SocialPostRepository repository = mock(SocialPostRepository.class);
    private final SocialPostPersistenceService service = new SocialPostPersistenceService(repository);

    private void aceitar(String permalink) {
        when(repository.existsBySourceAndExternalId(anyString(), anyString())).thenReturn(true);
        service.acceptNew(List.of(new NormalizedSocialPost("s", "1", "a", "t", Instant.EPOCH, permalink)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"javascript:alert(1)", "/relativo", "ftp://e.com/1", "https://u:p@e.com/1", "https://[::1"})
    void recusaPermalinkInseguro(String permalink) {
        assertThrows(IllegalArgumentException.class, () -> aceitar(permalink));
    }

    @Test
    void recusaPermalinkGrandeDemais() {
        assertThrows(IllegalArgumentException.class, () -> aceitar("https://e.com/" + "a".repeat(2_048)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://e.com/1", "http://e.com/1"})
    void aceitaPermalinkHttp(String permalink) {
        assertDoesNotThrow(() -> aceitar(permalink));
    }
}
