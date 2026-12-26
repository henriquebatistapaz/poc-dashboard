package dev.henrique.collectoroauth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Sem TCP: transporte FakeHttp em processo. */
class MastodonWriteServiceTest {
    private static final String TOKEN = "token-escrita-123";
    private FakeHttp http;
    private final List<String> methods = new CopyOnWriteArrayList<>();
    private final List<String> paths = new CopyOnWriteArrayList<>();
    private final List<String> bodies = new CopyOnWriteArrayList<>();
    private final List<String> authHeaders = new CopyOnWriteArrayList<>();
    private int status = 200;
    private String responseBody = "{}";

    @BeforeEach
    void start() {
        http = new FakeHttp(request -> {
            methods.add(request.method());
            paths.add(request.uri().getPath());
            authHeaders.add(request.headers().firstValue("Authorization").orElse(null));
            bodies.add(FakeHttp.bodyOf(request));
            return new FakeHttp.Reply(status, responseBody.getBytes(StandardCharsets.UTF_8), Map.of());
        });
    }

    private MastodonWriteService service() {
        return new MastodonWriteService(new MastodonConfig(URI.create("http://127.0.0.1:9"), TOKEN), http);
    }

    @Test
    void publishSendsStatusAndReturnsCreatedPost() {
        responseBody = "{\"id\":\"99\",\"url\":\"https://x.test/@me/99\",\"content\":\"<p>Olá &amp; oi</p>\","
                + "\"created_at\":\"2026-11-22T10:00:00Z\",\"account\":{\"acct\":\"me\"}}";
        MastodonPost post = service().publish("Olá & oi", "unlisted");

        assertEquals("POST", methods.get(0));
        assertEquals("/api/v1/statuses", paths.get(0));
        assertEquals("Bearer " + TOKEN, authHeaders.get(0));
        assertTrue(bodies.get(0).contains("status=Ol%C3%A1+%26+oi"));
        assertTrue(bodies.get(0).contains("visibility=unlisted"));
        assertEquals("99", post.id());
        assertEquals("Olá & oi", post.text());
        assertEquals("me", post.accountAcct());
    }

    @Test
    void publishDefaultsToPublicVisibility() {
        responseBody = "{\"id\":\"1\"}";
        service().publish("teste", null);
        assertTrue(bodies.get(0).contains("visibility=public"));
    }

    @Test
    void publishRejectsInvalidInputBeforeNetwork() {
        MastodonWriteService service = service();
        assertThrows(IllegalArgumentException.class, () -> service.publish("  ", "public"));
        assertThrows(IllegalArgumentException.class, () -> service.publish("x".repeat(501), "public"));
        assertThrows(IllegalArgumentException.class, () -> service.publish("ok", "fofoca"));
        assertTrue(methods.isEmpty());
    }

    @Test
    void favouriteUsesStatusPathAndReturnsFlag() {
        responseBody = "{\"id\":\"42\",\"favourited\":true}";
        assertTrue(service().favourite("42"));
        assertEquals("POST", methods.get(0));
        assertEquals("/api/v1/statuses/42/favourite", paths.get(0));
    }

    @Test
    void deleteUsesDeleteMethod() {
        responseBody = "{\"id\":\"42\"}";
        service().delete("42");
        assertEquals("DELETE", methods.get(0));
        assertEquals("/api/v1/statuses/42", paths.get(0));
    }

    @Test
    void invalidStatusIdIsRejectedBeforeNetwork() {
        MastodonWriteService service = service();
        assertThrows(IllegalArgumentException.class, () -> service.delete("../admin"));
        assertThrows(IllegalArgumentException.class, () -> service.favourite("1?x=y"));
        assertThrows(IllegalArgumentException.class, () -> service.favourite(null));
        assertTrue(methods.isEmpty());
    }

    @Test
    void forbiddenScopeErrorDoesNotLeakToken() {
        status = 403;
        responseBody = "{\"error\":\"insufficient scope\"}";
        MastodonException error = assertThrows(MastodonException.class, () -> service().delete("42"));
        assertFalse(error.getMessage().contains(TOKEN));
        assertTrue(error.getMessage().contains("403"));
    }
}
