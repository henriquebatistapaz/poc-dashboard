package dev.henrique.collector.source;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.InetAddress;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class Cobertura100SourceTest {

    @Test
    void restJsonSupportRemainingBranches() throws Exception {
        var mapper = new ObjectMapper();
        // Entidade numérica grande demais para parseInt cai no catch.
        assertEquals("ab", RestJsonSupport.text("a&#9999999999;b"));
        assertEquals("A", RestJsonSupport.text("&#65;"));
        // value com nó objeto devolve o default (null).
        assertEquals("", RestJsonSupport.value(mapper.readTree("{\"a\":{\"b\":1}}"), "a"));
        assertEquals("x", RestJsonSupport.value(mapper.readTree("{\"a\":\"x\"}"), "a"));
        // first pula brancos e devolve o primeiro válido; sem válido devolve null.
        assertEquals("ok", RestJsonSupport.first(mapper.readTree("{\"a\":\"  \",\"b\":\"ok\"}"), "a", "b"));
        assertNull(RestJsonSupport.first(mapper.readTree("{}"), "a"));
        // instant válido e inválido.
        assertNotNull(RestJsonSupport.instant("2026-01-01T00:00:00Z"));
        assertNull(RestJsonSupport.instant("ontem"));
        // safeUri: só candidatos vazios devolve null no fim do laço.
        assertNull(RestJsonSupport.safeUri(null, "   ", ""));
        assertNull(RestJsonSupport.safeUri());
        assertEquals("https://e.com", RestJsonSupport.safeUri("", "https://e.com").toString());
        assertNull(RestJsonSupport.safeUri("ftp://e.com"));
        assertNull(RestJsonSupport.safeUri("https://u:p@e.com"));
        assertNull(RestJsonSupport.safeUri("/relativo"));
        assertNull(RestJsonSupport.safeUri("http://[::1"));
        // cleanTitle curto e em branco.
        assertEquals("Titulo", RestJsonSupport.cleanTitle("<p>Titulo</p>"));
        assertNull(RestJsonSupport.cleanTitle("   "));
        // items com campo lista e item nulo filtrado.
        var items = RestJsonSupport.items(mapper.readTree("{\"list\":[{\"id\":\"1\"},{\"id\":null}]}"),
                "list", CollectorSource.GITHUB,
                node -> RestJsonSupport.item(CollectorSource.GITHUB,
                        RestJsonSupport.value(node, "id"), "t", URI.create("https://e.com"), null));
        assertEquals(1, items.size());
        assertThrows(SourceAccessException.class, () -> RestJsonSupport.items(
                mapper.readTree("[]"), "list", CollectorSource.GITHUB, node -> null));
        // appendQuery sem query prévia.
        assertEquals("https://e.com?b=2",
                RestJsonSupport.appendQuery(URI.create("https://e.com"), Map.of("b", "2")).toString());
    }

    @Test
    void restJsonClientRemainingBranches() throws Exception {
        FakeHttpClient http = new FakeHttpClient();
        URI endpoint = URI.create("http://127.0.0.1:18080");

        http.responseCode = 300;
        http.response = "[]";
        assertThrows(SourceAccessException.class, () -> http.client(endpoint).get(endpoint, Map.of()));

        http.responseCode = 200;
        http.contentEncoding = "identity";
        http.response = "[1]";
        assertEquals(1, http.client(endpoint).get(endpoint, Map.of()).size());

        http.contentEncoding = "br";
        assertEquals(1, http.client(endpoint).get(endpoint, Map.of()).size());
        http.contentEncoding = null;

        http.response = "\"texto\"";
        assertThrows(SourceAccessException.class, () -> http.client(endpoint).get(endpoint, Map.of()));
        http.response = "true";
        assertThrows(SourceAccessException.class, () -> http.client(endpoint).get(endpoint, Map.of()));
        http.response = "{\"ok\":true}";
        assertTrue(http.client(endpoint).get(endpoint,
                Map.of("Accept", "application/json", "X-Extra", "1")).path("ok").asBoolean());

        // Origem oficial HTTPS sem porta explícita (porta efetiva 443 dos dois lados).
        http.response = "[]";
        var official = new RestJsonClient(URI.create("https://api.github.com"), http, new ObjectMapper());
        assertEquals(0, official.get(URI.create("https://api.github.com/search"), Map.of()).size());
        assertThrows(SourceAccessException.class,
                () -> official.get(URI.create("https://api.github.com:8443/search"), Map.of()));

        // Teto de itens por resposta REST.
        var many = new ObjectMapper().readTree("[" + "{},".repeat(1004) + "{}]");
        var capped = RestJsonSupport.items(many, null, CollectorSource.GITHUB,
                node -> RestJsonSupport.item(CollectorSource.GITHUB, "1", "t",
                        URI.create("https://e.com"), null));
        assertEquals(1_000, capped.size());

        // Hosts oficiais e loopback IPv6.
        assertNotNull(new RestJsonClient(URI.create("https://api.github.com"), http, new ObjectMapper()));
        assertNotNull(new RestJsonClient(URI.create("http://[::1]:8080"), http, new ObjectMapper()));
        assertThrows(IllegalArgumentException.class,
                () -> new RestJsonClient(URI.create("http://[::1]:0"), http, new ObjectMapper()));
    }

    @Test
    void policyDefaultConstructorAndPublicBranches() throws Exception {
        var policy = new PublicHttpsFeedUrlPolicy();
        assertThrows(IllegalArgumentException.class, () -> policy.validate("http://e.com/rss"));
        assertThrows(IllegalArgumentException.class, () -> policy.validate(null));

        var resolving = new PublicHttpsFeedUrlPolicy(
                host -> new InetAddress[]{InetAddress.getByAddress(host, new byte[]{8, 8, 8, 8})});
        assertEquals("https://e.com/rss", resolving.validate("https://e.com/rss").toString());

        // IPv6 global unicast válido e faixas especiais rejeitadas.
        assertTrue(PublicHttpsFeedUrlPolicy.isPublic(InetAddress.getByAddress("h",
                new byte[]{0x26, 0x06, 0x47, 0x00, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1})));
        List<byte[]> rejected = List.of(
                new byte[]{0x20, 0x01, 0x00, 0x00, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1},
                new byte[]{0x20, 0x01, 0x0d, (byte) 0xb8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1},
                new byte[]{0x20, 0x02, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1},
                new byte[]{0x3f, (byte) 0xff, 0x00, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1},
                new byte[]{0x00, 0x64, (byte) 0xff, (byte) 0x9b, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1});
        for (byte[] ip : rejected) {
            assertEquals(false, PublicHttpsFeedUrlPolicy.isPublic(InetAddress.getByAddress("h", ip)));
        }
    }

    @Test
    void collectorServiceSourcesAndUnavailable() throws Exception {
        var service = new CollectorService(new SourceRegistry(), null, null);
        assertEquals(13, service.sources().size());
        assertThrows(SourceAccessException.class, () -> service.collect(CollectorSource.ISSUU, "x"));
        assertThrows(SourceAccessException.class, () -> service.collect(CollectorSource.GOOGLE_NEWS, "x"));

        // UNVERIFIED também desabilita (registro real não tem nenhum hoje).
        var registry = new SourceRegistry();
        var field = SourceRegistry.class.getDeclaredField("capabilities");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        var capabilities = (java.util.Map<CollectorSource, SourceCapability>) field.get(registry);
        capabilities.put(CollectorSource.GITHUB,
                new SourceCapability(CollectorSource.GITHUB, CapabilityStatus.UNVERIFIED, "sem prova"));
        var unverified = new CollectorService(registry, null, null);
        assertThrows(SourceAccessException.class, () -> unverified.collect(CollectorSource.GITHUB, "x"));
    }

    @Test
    void wikipediaShapeBranches() {
        FakeHttpClient http = new FakeHttpClient();
        URI endpoint = URI.create("http://127.0.0.1:18080/wiki");
        http.response = "{}";
        assertThrows(SourceAccessException.class,
                () -> new WikipediaCollector(http.client(endpoint)).collect("java"));
        http.response = "{\"query\":[]}";
        assertThrows(SourceAccessException.class,
                () -> new WikipediaCollector(http.client(endpoint)).collect("java"));
        http.response = "{\"query\":{\"search\":[{\"title\":\"Sem id\"},{\"pageid\":7,\"title\":\"Com id\"}]}}";
        var items = new WikipediaCollector(http.client(endpoint)).collect("java");
        assertEquals(1, items.size());
        assertEquals("7", items.getFirst().sourceId());
    }

    @Test
    void emptyRestBodyIsInvalidJson() {
        FakeHttpClient http = new FakeHttpClient();
        URI endpoint = URI.create("http://127.0.0.1:18080");
        http.response = "";
        assertThrows(SourceAccessException.class, () -> http.client(endpoint).get(endpoint, Map.of()));
    }
}
