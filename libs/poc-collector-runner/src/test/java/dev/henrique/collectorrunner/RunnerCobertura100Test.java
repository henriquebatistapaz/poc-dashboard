package dev.henrique.collectorrunner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.henrique.collector.source.CollectorService;
import dev.henrique.collectorrunner.application.PostRetentionJob;
import dev.henrique.collectorrunner.application.SocialPostPersistenceService;
import dev.henrique.collectorrunner.domain.NormalizedSocialPost;
import dev.henrique.collectorrunner.events.CollectedEvents;
import dev.henrique.collectorrunner.integration.CollectedItemInput;
import dev.henrique.collectorrunner.integration.CollectedItemWriter;
import dev.henrique.collectorrunner.integration.CollectionRunner;
import dev.henrique.collectorrunner.integration.CollectionSource;
import dev.henrique.collectorrunner.integration.DefaultCollectionGateway;
import dev.henrique.collectorrunner.persistence.SocialPostEntity;
import dev.henrique.collectorrunner.persistence.SocialPostRepository;
import dev.henrique.rsscollector.application.FeedDocumentFetcher;
import dev.henrique.rsscollector.application.RssFeedLinkValidator;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** Ramos restantes da cobertura: só mocks/fixtures, nenhum serviço real. */
class RunnerCobertura100Test {

    @Test
    void retencaoSemLinhasRemovidasNaoLogaNemFalha() {
        SocialPostPersistenceService posts = mock(SocialPostPersistenceService.class);
        when(posts.deleteCreatedBefore(any())).thenReturn(0L);
        new PostRetentionJob(posts, 30).pruneExpiredPosts();
        verify(posts).deleteCreatedBefore(any());
    }

    @Test
    void acceptNewRegistraEventoQuandoOutboxEstaAtivo() {
        SocialPostRepository repo = mock(SocialPostRepository.class);
        CollectedEvents events = mock(CollectedEvents.class);
        var post = new NormalizedSocialPost("alpha", "post-1", "autor", "texto",
                Instant.parse("2026-01-01T00:00:00Z"), "https://example.test/1");
        when(repo.existsBySourceAndExternalId("alpha", "post-1")).thenReturn(false);
        when(repo.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        SocialPostPersistenceService service = new SocialPostPersistenceService(repo);
        ReflectionTestUtils.setField(service, "events", events);

        assertEquals(List.of(post), service.acceptNew(List.of(post)));
        verify(events).record(post);
    }

    @Test
    void deleteCreatedBeforeDelegaParaORepositorio() {
        SocialPostRepository repo = mock(SocialPostRepository.class);
        Instant cutoff = Instant.parse("2026-01-01T00:00:00Z");
        when(repo.deleteByCreatedAtBefore(cutoff)).thenReturn(7L);
        assertEquals(7L, new SocialPostPersistenceService(repo).deleteCreatedBefore(cutoff));
    }

    @Test
    void writerFazRollbackLimpoSemSuprimirOErroOriginal() throws Exception {
        DataSource ds = mock(DataSource.class);
        Connection conn = mock(Connection.class);
        PreparedStatement ps = mock(PreparedStatement.class);
        when(ds.getConnection()).thenReturn(conn);
        when(conn.prepareStatement(anyString())).thenReturn(ps);
        when(ps.executeUpdate()).thenThrow(new SQLException("insert failed"));

        var writer = new CollectedItemWriter(ds);
        var batch = List.of(new CollectedItemInput("s", "1", "t", "https://example.com/1", null));
        SQLException thrown = assertThrows(SQLException.class, () -> writer.write(batch));
        assertEquals(0, thrown.getSuppressed().length);
        verify(conn).rollback();
    }

    private DefaultCollectionGateway gatewayComFetcher(FeedDocumentFetcher fetcher) {
        var urls = new RssFeedLinkValidator();
        return new DefaultCollectionGateway(mock(CollectorService.class), fetcher,
                new dev.henrique.rsscollector.application.RssFeedParser(urls), urls);
    }

    @Test
    void rssComFalhaDeIoViraErroDeColeta() {
        var gateway = gatewayComFetcher(url -> {
            throw new IOException("offline");
        });
        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> gateway.collect(CollectionSource.RSS, "https://example.org/feed"));
        assertEquals("Feed collection failed", thrown.getMessage());
    }

    @Test
    void rssInterrompidoRestauraFlagDeInterrupcao() {
        var gateway = gatewayComFetcher(url -> {
            throw new InterruptedException("parou");
        });
        try {
            IllegalStateException thrown = assertThrows(IllegalStateException.class,
                    () -> gateway.collect(CollectionSource.RSS, "https://example.org/feed"));
            assertEquals("Feed collection interrupted", thrown.getMessage());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted(); // limpa a flag para os próximos testes
        }
        assertFalse(Thread.currentThread().isInterrupted());
    }

    @Test
    void rssSemSha256ViraErroDeColeta() {
        var gateway = gatewayComFetcher(url -> "<rss version=\"2.0\"><channel/></rss>");
        try (var mocked = mockStatic(MessageDigest.class)) {
            mocked.when(() -> MessageDigest.getInstance("SHA-256"))
                    .thenThrow(new NoSuchAlgorithmException("sem sha"));
            IllegalStateException thrown = assertThrows(IllegalStateException.class,
                    () -> gateway.collect(CollectionSource.RSS, "https://example.org/feed"));
            assertEquals("SHA-256 unavailable", thrown.getMessage());
        }
    }

    @Test
    void runnerRejeitaInputNuloAntesDeColetar() {
        var runner = new CollectionRunner(mock(dev.henrique.collectorrunner.integration.CollectionGateway.class),
                mock(CollectedItemWriter.class));
        assertThrows(IllegalArgumentException.class, () -> runner.run(CollectionSource.RSS, null));
    }

    @Test
    void entidadeMapeiaPostSemAlterarCampos() {
        var post = new NormalizedSocialPost(" alpha ", " post-9 ", "autor", "texto",
                Instant.parse("2026-01-01T00:00:00Z"), "https://example.test/9");
        SocialPostEntity entity = new SocialPostEntity(post);
        assertEquals("alpha", entity.getSource());
        assertEquals("post-9", entity.getExternalId());
        assertEquals(new NormalizedSocialPost("alpha", "post-9", "autor", "texto",
                post.publishedAt(), post.permalink()), entity.toDomain());
    }
}
