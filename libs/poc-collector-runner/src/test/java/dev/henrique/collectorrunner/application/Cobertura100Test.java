package dev.henrique.collectorrunner.application;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import dev.henrique.collector.feed.RssFeedParser;
import dev.henrique.collector.source.CollectorService;
import dev.henrique.collector.source.SourceRegistry;
import dev.henrique.collectorrunner.api.SocialPostController;
import dev.henrique.collectorrunner.domain.NormalizedSocialPost;
import dev.henrique.collectorrunner.integration.CollectionRunner;
import dev.henrique.collectorrunner.integration.CollectionSource;
import dev.henrique.collectorrunner.integration.CollectedItemWriter;
import dev.henrique.collectorrunner.integration.DefaultCollectionGateway;
import dev.henrique.collectorrunner.persistence.SocialPostRepository;
import dev.henrique.rsscollector.application.RssFeedLinkValidator;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Cobertura 100%: validações e erros do runner. */
class Cobertura100Test {
    private static NormalizedSocialPost post(String source, String id) {
        return new NormalizedSocialPost(source, id, "autor", "texto",
                Instant.parse("2026-01-01T00:00:00Z"), "https://example.org/" + id);
    }

    @Test
    void persistenceValidations() {
        SocialPostRepository repo = mock(SocialPostRepository.class);
        var service = new SocialPostPersistenceService(repo);
        Instant t1 = Instant.parse("2026-01-01T00:00:00Z");
        Instant t2 = Instant.parse("2026-01-02T00:00:00Z");
        assertThrows(IllegalArgumentException.class, () -> service.search(null, null, null, null, -1, 20));
        assertThrows(IllegalArgumentException.class, () -> service.search(null, null, null, null, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> service.search(null, null, null, null, 0, 101));
        assertThrows(IllegalArgumentException.class, () -> service.search(null, null, t2, t1, 0, 20));
        assertThrows(IllegalArgumentException.class,
                () -> service.search("x".repeat(101), null, null, null, 0, 20));
        assertThrows(IllegalArgumentException.class,
                () -> service.search(null, "x".repeat(201), null, null, 0, 20));
        when(repo.search(any(), any(), any(), any(), any())).thenReturn(new PageImpl<>(List.of()));
        service.search(" ", " ", t1, null, 0, 20);
        service.search(" fonte ", " busca ", null, t2, 0, 100);
        service.search(null, null, t1, t1, 0, 1);
        assertThrows(IllegalArgumentException.class, () -> service.delete(null, "id"));
        assertThrows(IllegalArgumentException.class, () -> service.delete(" ", "id"));
        assertThrows(IllegalArgumentException.class, () -> service.delete("fonte", null));
        assertThrows(IllegalArgumentException.class, () -> service.delete("fonte", " "));
        when(repo.deleteBySourceAndExternalId("fonte", "id")).thenReturn(0L);
        assertFalse(service.delete(" fonte ", " id "));
        when(repo.deleteBySourceAndExternalId("fonte", "id2")).thenReturn(1L);
        assertTrue(service.delete("fonte", "id2"));
        assertThrows(IllegalArgumentException.class, () -> service.deleteCreatedBefore(null));
        when(repo.deleteByCreatedAtBefore(t1)).thenReturn(2L);
        assertEquals(2L, service.deleteCreatedBefore(t1));
        assertThrows(IllegalArgumentException.class, () -> service.acceptNew(List.of(post(null, "id"))));
        assertThrows(IllegalArgumentException.class, () -> service.acceptNew(List.of(post(" ", "id"))));
        assertThrows(IllegalArgumentException.class, () -> service.acceptNew(List.of(post("fonte", null))));
        assertThrows(IllegalArgumentException.class, () -> service.acceptNew(List.of(post("fonte", " "))));
        assertThrows(IllegalArgumentException.class,
                () -> service.acceptNew(List.of(post("x".repeat(101), "id"))));
        assertThrows(IllegalArgumentException.class,
                () -> service.acceptNew(List.of(post("fonte", "x".repeat(501)))));
    }

    @Test
    void retentionSemRemocao() {
        SocialPostPersistenceService posts = mock(SocialPostPersistenceService.class);
        when(posts.deleteCreatedBefore(any())).thenReturn(0L);
        new PostRetentionJob(posts, 7).pruneExpiredPosts();
        verify(posts).deleteCreatedBefore(any());
    }

    @Test
    void gatewayRssErros() {
        var urls = new RssFeedLinkValidator();
        var collectors = mock(CollectorService.class);
        var ioGateway = new DefaultCollectionGateway(collectors,
                url -> { throw new IOException("rede"); },
                new dev.henrique.rsscollector.application.RssFeedParser(urls), urls);
        assertThrows(IllegalStateException.class,
                () -> ioGateway.collect(CollectionSource.RSS, "https://example.org/feed"));
        var interruptGateway = new DefaultCollectionGateway(collectors,
                url -> { throw new InterruptedException("pare"); },
                new dev.henrique.rsscollector.application.RssFeedParser(urls), urls);
        assertThrows(IllegalStateException.class,
                () -> interruptGateway.collect(CollectionSource.RSS, "https://example.org/feed"));
        assertTrue(Thread.interrupted());
    }

    @Test
    void runnerInputNulo() {
        var runner = new CollectionRunner(mock(dev.henrique.collectorrunner.integration.CollectionGateway.class),
                mock(CollectedItemWriter.class));
        assertThrows(IllegalArgumentException.class, () -> runner.run(CollectionSource.RSS, null));
    }

    @Test
    void controllerBranches() throws Exception {
        SocialPostPersistenceService posts = mock(SocialPostPersistenceService.class);
        var controller = new SocialPostController(posts);
        var ex = assertThrows(ResponseStatusException.class, () -> controller.ingest(null));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        var field = SocialPostController.class.getDeclaredField("adminApiKey");
        field.setAccessible(true);
        // sem chave configurada: tudo proibido
        field.set(controller, null);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> controller.delete("fonte", "id", "qualquer")).getStatusCode());
        field.set(controller, " ");
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> controller.delete("fonte", "id", "qualquer")).getStatusCode());
        field.set(controller, "chave-teste");
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> controller.delete("fonte", "id", null)).getStatusCode());
        when(posts.delete("fonte", "id")).thenReturn(false);
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> controller.delete("fonte", "id", "chave-teste")).getStatusCode());
        when(posts.delete(" ", "id")).thenThrow(new IllegalArgumentException("obrigatório"));
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                () -> controller.delete(" ", "id", "chave-teste")).getStatusCode());
    }
}
