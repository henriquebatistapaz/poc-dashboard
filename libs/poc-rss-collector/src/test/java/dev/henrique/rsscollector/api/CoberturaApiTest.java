package dev.henrique.rsscollector.api;

import static org.junit.jupiter.api.Assertions.*;

import dev.henrique.rsscollector.application.FeedDocumentFetcher;
import dev.henrique.rsscollector.application.FeedRegistryService;
import dev.henrique.rsscollector.application.FeedUrlValidationService;
import dev.henrique.rsscollector.application.RssFeedLinkValidator;
import dev.henrique.rsscollector.application.RssFeedParser;
import dev.henrique.rsscollector.application.RssFeedValidator;
import java.io.IOException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Cobertura 100% dos controllers: erros mapeados para status HTTP. */
class CoberturaApiTest {
    private static final String RSS = """
            <rss version="2.0"><channel><item><title>A</title>
            <link>https://example.org/a</link></item></channel></rss>""";

    private FeedRegistryService registry(FeedDocumentFetcher fetcher) {
        var linkValidator = new RssFeedLinkValidator();
        var parser = new RssFeedParser(linkValidator);
        return new FeedRegistryService(linkValidator, fetcher,
                new RssFeedValidator(linkValidator, parser), parser);
    }

    private static void assertStatus(HttpStatus esperado, Runnable acao) {
        var ex = assertThrows(ResponseStatusException.class, acao::run);
        assertEquals(esperado, ex.getStatusCode());
    }

    @Test
    void registryControllerBranches() {
        var controller = new FeedRegistryController(registry(url -> RSS));
        assertStatus(HttpStatus.BAD_REQUEST, () -> controller.register(null));
        assertStatus(HttpStatus.BAD_REQUEST,
                () -> controller.register(new FeedRegistryController.FeedRegistrationRequest(null)));
        assertStatus(HttpStatus.BAD_REQUEST,
                () -> controller.register(new FeedRegistryController.FeedRegistrationRequest(" ")));
        assertStatus(HttpStatus.BAD_REQUEST,
                () -> controller.register(new FeedRegistryController.FeedRegistrationRequest("não-url")));
        var criado = controller.register(
                new FeedRegistryController.FeedRegistrationRequest("https://example.org/feed.xml"));
        assertEquals(HttpStatus.CREATED, criado.getStatusCode());
        UUID id = criado.getBody().id();
        assertEquals(1, controller.listFeeds().size());
        assertEquals(1, controller.refresh(id).totalCount());
        assertStatus(HttpStatus.NOT_FOUND, () -> controller.refresh(UUID.randomUUID()));
        assertEquals(1, controller.listLinks(null, null, null).size());
        assertEquals(0, controller.listLinks(id, Instant.parse("2026-01-01T00:00:00Z"),
                Instant.parse("2027-01-01T00:00:00Z")).size());
        assertStatus(HttpStatus.BAD_REQUEST, () -> controller.listLinks(null,
                Instant.parse("2027-01-01T00:00:00Z"), Instant.parse("2026-01-01T00:00:00Z")));
        controller.listLinks(null, Instant.parse("2026-01-01T00:00:00Z"), null);
        controller.listLinks(null, null, Instant.parse("2027-01-01T00:00:00Z"));
        // IOException e InterruptedException no register/refresh
        var ioController = new FeedRegistryController(registry(url -> { throw new IOException("rede"); }));
        assertStatus(HttpStatus.BAD_GATEWAY, () -> ioController.register(
                new FeedRegistryController.FeedRegistrationRequest("https://example.org/feed.xml")));
        var interruptController = new FeedRegistryController(
                registry(url -> { throw new InterruptedException("pare"); }));
        assertStatus(HttpStatus.BAD_GATEWAY, () -> interruptController.register(
                new FeedRegistryController.FeedRegistrationRequest("https://example.org/feed.xml")));
        assertTrue(Thread.interrupted());
        // refresh com falha: registra ok, depois fetcher quebra
        String[] documento = {RSS};
        var registryMutavel = registry(url -> {
            if (documento[0] == null) throw new IOException("rede");
            return documento[0];
        });
        var mutavel = new FeedRegistryController(registryMutavel);
        UUID id2 = mutavel.register(new FeedRegistryController.FeedRegistrationRequest(
                "https://example.org/feed.xml")).getBody().id();
        documento[0] = null;
        assertStatus(HttpStatus.BAD_GATEWAY, () -> mutavel.refresh(id2));
        var registryInterrupt = registry(url -> {
            if (documento[0] == null) throw new InterruptedException("pare");
            return documento[0];
        });
        documento[0] = RSS;
        var interruptRefresh = new FeedRegistryController(registryInterrupt);
        UUID id3 = interruptRefresh.register(new FeedRegistryController.FeedRegistrationRequest(
                "https://example.org/feed.xml")).getBody().id();
        documento[0] = null;
        assertStatus(HttpStatus.BAD_GATEWAY, () -> interruptRefresh.refresh(id3));
        assertTrue(Thread.interrupted());
        // registry cheio -> 503
        var cheio = new FeedRegistryController(registry(url -> RSS));
        for (int i = 0; i < 100; i++) {
            cheio.register(new FeedRegistryController.FeedRegistrationRequest(
                    "https://example.org/feed" + i + ".xml"));
        }
        assertStatus(HttpStatus.SERVICE_UNAVAILABLE, () -> cheio.register(
                new FeedRegistryController.FeedRegistrationRequest("https://example.org/feed100.xml")));
    }

    @Test
    void validationControllerBranches() {
        var linkValidator = new RssFeedLinkValidator();
        var parser = new RssFeedParser(linkValidator);
        var validator = new RssFeedValidator(linkValidator, parser);
        var controller = new FeedValidationController(
                new FeedUrlValidationService(linkValidator, url -> RSS, validator, parser));
        assertStatus(HttpStatus.BAD_REQUEST, () -> controller.validate(null));
        assertStatus(HttpStatus.BAD_REQUEST,
                () -> controller.validate(new FeedValidationController.FeedValidationRequest(null)));
        assertStatus(HttpStatus.BAD_REQUEST,
                () -> controller.validate(new FeedValidationController.FeedValidationRequest(" ")));
        assertStatus(HttpStatus.BAD_REQUEST,
                () -> controller.validate(new FeedValidationController.FeedValidationRequest("não-url")));
        var ok = controller.validate(
                new FeedValidationController.FeedValidationRequest("https://example.org/feed.xml"));
        assertEquals(HttpStatus.OK, ok.getStatusCode());
        assertTrue(ok.getBody().valid());
        var ioController = new FeedValidationController(new FeedUrlValidationService(
                linkValidator, url -> { throw new IOException("rede"); }, validator, parser));
        assertStatus(HttpStatus.BAD_GATEWAY, () -> ioController.validate(
                new FeedValidationController.FeedValidationRequest("https://example.org/feed.xml")));
        var interruptController = new FeedValidationController(new FeedUrlValidationService(
                linkValidator, url -> { throw new InterruptedException("pare"); }, validator, parser));
        assertStatus(HttpStatus.BAD_GATEWAY, () -> interruptController.validate(
                new FeedValidationController.FeedValidationRequest("https://example.org/feed.xml")));
        assertTrue(Thread.interrupted());
    }
}
