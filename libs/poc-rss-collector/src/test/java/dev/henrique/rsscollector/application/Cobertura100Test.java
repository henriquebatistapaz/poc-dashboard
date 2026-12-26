package dev.henrique.rsscollector.application;

import static org.junit.jupiter.api.Assertions.*;

import dev.henrique.rsscollector.domain.FeedItem;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Cobertura 100%: branches de validação/parsing/registry não exercitados antes. */
class Cobertura100Test {
    private static final String FEED = "https://example.org/feed.xml";
    private static final String RSS = """
            <rss version="2.0"><channel><title>C</title>
            <item><title>A</title><link>https://example.org/a?utm_source=x&amp;id=1</link>
            <guid>g1</guid><pubDate>Thu, 05 Nov 2026 10:00:00 GMT</pubDate></item>
            <item><title>B</title><link>https://example.org/b</link></item>
            </channel></rss>""";
    private static final String ATOM = """
            <feed xmlns="http://www.w3.org/2005/Atom"><id>urn:feed</id><title>F</title>
            <updated>2026-11-05T10:00:00Z</updated>
            <entry><id>e1</id><title>A</title><link href="/a"/>
            <published>2026-11-05T10:00:00Z</published></entry>
            </feed>""";

    @Test
    void linkValidatorBranches() throws Exception {
        var validator = new RssFeedLinkValidator();
        assertFalse(validator.isValidFeedUrl(null));
        assertFalse(validator.isValidFeedUrl(" "));
        assertFalse(validator.isValidFeedUrl("/relativo"));
        assertFalse(validator.isValidFeedUrl("example.org/feed"));
        assertFalse(validator.isValidFeedUrl("https:///sem-host"));
        assertFalse(validator.isValidFeedUrl("https://user@example.org/feed"));
        assertFalse(validator.isValidFeedUrl("https://example.org/feed#frag"));
        assertFalse(validator.isValidFeedUrl("ftp://example.org/feed"));
        assertFalse(validator.isValidFeedUrl("https://exa mple.org/feed"));
        assertFalse(validator.isValidFeedUrl("https://localhost/feed"));
        assertFalse(validator.isValidFeedUrl("https://app.localhost/feed"));
        assertFalse(validator.isValidFeedUrl("https://app.local/feed"));
        assertFalse(validator.isValidFeedUrl("https://app.internal/feed"));
        assertTrue(validator.isValidFeedUrl(" https://example.org/feed "));
        assertTrue(validator.isValidFeedUrl("http://example.org/feed"));
        assertTrue(validator.isValidFeedUrl("https://8.8.8.8/feed"));
        for (String ip : List.of("127.0.0.1", "10.0.0.1", "192.168.0.1", "172.16.0.1", "169.254.0.1",
                "224.0.0.1", "0.0.0.0", "100.64.0.1", "192.0.0.1", "192.0.2.1", "192.88.99.1",
                "198.18.0.1", "198.19.0.1", "240.0.0.1", "999.999.999.999")) {
            assertFalse(validator.isValidFeedUrl("https://" + ip + "/feed"), ip);
        }
        for (String ip : List.of("[::1]", "[fe80::1]", "[fd00::1]", "[ff02::1]", "[2001:db8::1]")) {
            assertFalse(validator.isValidFeedUrl("https://" + ip + "/feed"), ip);
        }
        assertTrue(validator.isValidFeedUrl("https://[2606:4700:4700::1111]/feed"));
        // resolvesOnlyToPublicAddresses
        assertFalse(validator.resolvesOnlyToPublicAddresses("https://127.0.0.1/feed"));
        assertTrue(validator.resolvesOnlyToPublicAddresses("https://8.8.8.8/feed"));
        assertFalse(validator.resolvesOnlyToPublicAddresses("não-url"));
        assertFalse(validator.resolvesOnlyToPublicAddresses("https://host-inexistente-xyz.invalid/feed"));
        var publico = new RssFeedLinkValidator(
                host -> new InetAddress[]{InetAddress.getByName("8.8.8.8")});
        assertTrue(publico.resolvesOnlyToPublicAddresses("https://example.org/feed"));
        var privado = new RssFeedLinkValidator(
                host -> new InetAddress[]{InetAddress.getByName("8.8.8.8"), InetAddress.getByName("10.0.0.1")});
        assertFalse(privado.resolvesOnlyToPublicAddresses("https://example.org/feed"));
        var vazio = new RssFeedLinkValidator(host -> new InetAddress[0]);
        assertFalse(vazio.resolvesOnlyToPublicAddresses("https://example.org/feed"));
        var erro = new RssFeedLinkValidator(host -> { throw new Exception("dns"); });
        assertFalse(erro.resolvesOnlyToPublicAddresses("https://example.org/feed"));
        // varredura de faixas IPv4/IPv6 via URL
        for (int a : new int[]{0, 8, 10, 100, 127, 169, 172, 192, 198, 203, 223, 224, 240}) {
            for (int b : new int[]{0, 2, 16, 18, 19, 31, 32, 51, 63, 64, 88, 99, 113, 127, 128, 168, 254}) {
                for (int c : new int[]{0, 1, 2, 99, 113}) {
                    validator.isValidFeedUrl("https://" + a + "." + b + "." + c + ".1/feed");
                }
            }
        }
        for (String ip : List.of("[2001:4860:4860::8888]", "[3fff::1]", "[64:ff9b::1]", "[100::1]",
                "[fe80::1]", "[fec0::1]", "[ff00::1]", "[2001:db9::1]", "[2001:0c8::1]",
                "[2002:db8::1]")) {
            validator.isValidFeedUrl("https://" + ip + "/feed");
        }
    }

    @Test
    void linkNormalizerBranches() throws Exception {
        var normalizer = new RssFeedLinkNormalizer();
        assertNull(normalizer.normalize(null));
        assertNull(normalizer.normalize(URI.create("/relativo")));
        assertNull(normalizer.normalize(URI.create("example.org/a")));
        assertNull(normalizer.normalize(URI.create("https:///sem-host")));
        assertNull(normalizer.normalize(URI.create("https://user@example.org/a")));
        assertNull(normalizer.normalize(URI.create("ftp://example.org/a")));
        assertEquals("http://example.org/a", normalizer.normalize(URI.create("HTTP://EXAMPLE.ORG:80/a")).toString());
        assertEquals("https://example.org/a", normalizer.normalize(URI.create("https://example.org:443/a")).toString());
        assertEquals("https://example.org:8443/a", normalizer.normalize(URI.create("https://example.org:8443/a")).toString());
        assertEquals("http://example.org:8080/a", normalizer.normalize(URI.create("http://example.org:8080/a")).toString());
        assertEquals("https://[2606:4700:4700::1111]/a",
                normalizer.normalize(URI.create("https://[2606:4700:4700::1111]/a")).toString());
        assertEquals("https://example.org", normalizer.normalize(URI.create("https://example.org")).toString());
        assertEquals("https://example.org/a?id=1",
                normalizer.normalize(URI.create("https://example.org/a?utm_source=x&id=1&fbclid=y")).toString());
        assertEquals("https://example.org/a",
                normalizer.normalize(URI.create("https://example.org/a?utm_source=x&gclid=y")).toString());
        assertEquals("https://example.org/a?flag&id=1",
                normalizer.normalize(URI.create("https://example.org/a?flag&id=1")).toString());
        assertEquals("https://example.org/a?id=1",
                normalizer.normalize(URI.create("https://example.org/a?UTM_SOURCE=x&id=1")).toString());
        assertEquals("https://example.org/a?x=1",
                normalizer.normalize(URI.create("https://example.org/a?x=1&")).toString());
        assertEquals("https://example.org/a", normalizer.normalize(URI.create("https://example.org/a?")).toString());
        assertEquals("https://example.org/a%20b",
                normalizer.normalize(new URI("https", "example.org", "/a b", null)).toString());
        for (String param : List.of("dclid", "msclkid", "mc_cid", "mc_eid", "yclid")) {
            assertEquals("https://example.org/a",
                    normalizer.normalize(URI.create("https://example.org/a?" + param + "=1")).toString(), param);
        }
    }

    @Test
    void parserBranches() {
        var parser = new RssFeedParser(new RssFeedLinkValidator());
        var items = parser.parse(FEED, RSS);
        assertEquals(2, items.size());
        assertEquals("g1", items.get(0).id());
        assertEquals("https://example.org/a?id=1", items.get(0).link().toString());
        assertNotNull(items.get(0).publishedAt());
        assertEquals("https://example.org/b", items.get(1).id());
        assertNull(items.get(1).publishedAt());
        assertEquals(1, parser.parse(FEED, ATOM).size());
        assertTrue(parser.isValidFeedDocument(RSS));
        assertTrue(parser.isValidRssDocument(ATOM));
        assertFalse(parser.isValidFeedDocument("<html></html>"));
        assertFalse(parser.isValidFeedDocument("<rss version=\"2.0\"></rss>"));
        assertFalse(parser.isValidFeedDocument(
                "<feed xmlns=\"http://www.w3.org/2005/Atom\"><title>F</title></feed>"));
        assertFalse(parser.isValidFeedDocument(null));
        assertThrows(IllegalArgumentException.class, () -> parser.parse("não-url", RSS));
        assertThrows(IllegalArgumentException.class, () -> parser.parse(FEED, null));
        assertThrows(IllegalArgumentException.class, () -> parser.parse(FEED, " "));
        assertThrows(IllegalArgumentException.class, () -> parser.parse(FEED, "x".repeat(1_000_001)));
        assertThrows(IllegalArgumentException.class, () -> parser.parse(FEED, "<rss version=\"2.0\"></rss>"));
        assertThrows(IllegalArgumentException.class, () -> parser.parse(FEED, "<rss version=\"1.0\"><channel/></rss>"));
        assertThrows(IllegalArgumentException.class, () -> parser.parse(FEED, "<feed></feed>"));
        assertThrows(IllegalArgumentException.class, () -> parser.parse(FEED, "<rss version=\"2.0\"><channel>"));
        assertThrows(IllegalArgumentException.class, () -> parser.parse(FEED,
                "<?xml version=\"1.0\"?><!DOCTYPE rss [<!ENTITY x \"y\">]><rss version=\"2.0\"><channel/></rss>"));
        // itens inválidos ignorados, duplicados, datas
        var variado = parser.parse(FEED, """
                <rss version="2.0"><channel>
                <item><title>Sem link</title></item>
                <item><title>Link ruim</title><link>ftp://example.org/x</link></item>
                <item><title>Link vazio</title><link> </link></item>
                <item><title>Link espaço</title><link>https://exa mple.org/x</link></item>
                <item><title>A</title><link>https://example.org/a</link><guid>dup</guid>
                <pubDate>2026-11-05T10:00:00+03:00</pubDate></item>
                <item><title>A2</title><link>https://example.org/a2</link><guid>dup</guid></item>
                <item><link>https://example.org/sem-titulo</link><pubDate>ontem</pubDate></item>
                texto solto
                </channel></rss>""");
        assertEquals(2, variado.size());
        assertNotNull(variado.get(0).publishedAt());
        assertNull(variado.get(1).title());
        assertNull(variado.get(1).publishedAt());
        // Atom variantes de link
        var atomVariado = parser.parse(FEED, """
                <feed xmlns="http://www.w3.org/2005/Atom"><id>urn:f</id><title>F</title>
                <updated>2026-11-05T10:00:00Z</updated>
                <entry><title>Self</title><link rel="self" href="/self"/></entry>
                <entry><title>Tipo ruim depois bom</title>
                <link rel="alternate" type="application/pdf" href="/doc.pdf"/>
                <link rel="alternate" type="text/html" href="/pagina"/></entry>
                <entry><title>Só tipo ruim</title><link type="application/pdf" href="/so.pdf"/></entry>
                <entry><title>Href vazio</title><link href=""/></entry>
                <entry><title>Sem link</title></entry>
                <entry><id>e9</id><title>Xhtml</title>
                <link rel="alternate" type="application/xhtml+xml" href="/x"/>
                <updated>2026-11-06T10:00:00Z</updated></entry>
                <entry><title>Href inválido</title><link href="http://exa mple.org/"/></entry>
                </feed>""");
        assertEquals(3, atomVariado.size());
        // Atom inválido: sem id/title/updated
        assertThrows(IllegalArgumentException.class, () -> parser.parse(FEED,
                "<feed xmlns=\"http://www.w3.org/2005/Atom\"><title>F</title>"
                        + "<updated>2026-11-05T10:00:00Z</updated></feed>"));
        assertThrows(IllegalArgumentException.class, () -> parser.parse(FEED,
                "<feed xmlns=\"http://www.w3.org/2005/Atom\"><id>i</id>"
                        + "<updated>2026-11-05T10:00:00Z</updated></feed>"));
        assertThrows(IllegalArgumentException.class, () -> parser.parse(FEED,
                "<feed xmlns=\"http://www.w3.org/2005/Atom\"><id>i</id><title>F</title></feed>"));
        assertThrows(IllegalArgumentException.class, () -> parser.parse(FEED,
                "<feed xmlns=\"http://www.w3.org/2005/Atom\"><id>i</id><title>F</title>"
                        + "<updated>ontem</updated></feed>"));
        // limite de itens RSS e Atom
        StringBuilder muitos = new StringBuilder("<rss version=\"2.0\"><channel>");
        for (int i = 0; i < 1005; i++) {
            muitos.append("<item><title>T").append(i).append("</title><link>https://example.org/")
                    .append(i).append("</link></item>");
        }
        muitos.append("</channel></rss>");
        assertEquals(1000, parser.parse(FEED, muitos.toString()).size());
        StringBuilder muitosAtom = new StringBuilder(
                "<feed xmlns=\"http://www.w3.org/2005/Atom\"><id>i</id><title>F</title>"
                        + "<updated>2026-11-05T10:00:00Z</updated>");
        for (int i = 0; i < 1005; i++) {
            muitosAtom.append("<entry><title>T").append(i).append("</title><link href=\"/")
                    .append(i).append("\"/></entry>");
        }
        muitosAtom.append("</feed>");
        assertEquals(1000, parser.parse(FEED, muitosAtom.toString()).size());
    }

    static final class FakeConnection extends HttpURLConnection {
        int status = 200;
        String location;
        byte[] body = new byte[0];
        boolean disconnected;
        FakeConnection(URI uri) throws IOException { super(uri.toURL()); }
        @Override public void disconnect() { disconnected = true; }
        @Override public boolean usingProxy() { return false; }
        @Override public void connect() { }
        @Override public int getResponseCode() { return status; }
        @Override public String getHeaderField(String name) {
            return "Location".equals(name) ? location : null;
        }
        @Override public java.io.InputStream getInputStream() { return new ByteArrayInputStream(body); }
    }

    @Test
    void boundedFetcherBranches() throws Exception {
        var validator = new RssFeedLinkValidator();
        new BoundedFeedHttpFetcher(validator);
        assertThrows(NullPointerException.class, () -> new BoundedFeedHttpFetcher(validator, null));
        // sucesso
        var ok = new BoundedFeedHttpFetcher(validator, uri -> {
            var c = new FakeConnection(uri);
            c.body = RSS.getBytes(StandardCharsets.UTF_8);
            return c;
        });
        assertEquals(RSS, ok.fetch("https://8.8.8.8/feed"));
        // destino não público
        assertThrows(IOException.class, () -> ok.fetch("https://127.0.0.1/feed"));
        // status erro
        var erro = new BoundedFeedHttpFetcher(validator, uri -> {
            var c = new FakeConnection(uri); c.status = 500; return c;
        });
        assertThrows(IOException.class, () -> erro.fetch("https://8.8.8.8/feed"));
        var erro199 = new BoundedFeedHttpFetcher(validator, uri -> {
            var c = new FakeConnection(uri); c.status = 199; return c;
        });
        assertThrows(IOException.class, () -> erro199.fetch("https://8.8.8.8/feed"));
        // redirect ok, sem location, inseguro, limite
        var redirect = new BoundedFeedHttpFetcher(validator, uri -> {
            var c = new FakeConnection(uri);
            if (uri.getPath().equals("/feed")) { c.status = 301; c.location = "/novo"; }
            else c.body = RSS.getBytes(StandardCharsets.UTF_8);
            return c;
        });
        assertEquals(RSS, redirect.fetch("https://8.8.8.8/feed"));
        var semLocation = new BoundedFeedHttpFetcher(validator, uri -> {
            var c = new FakeConnection(uri); c.status = 302; return c;
        });
        assertThrows(IOException.class, () -> semLocation.fetch("https://8.8.8.8/feed"));
        var inseguro = new BoundedFeedHttpFetcher(validator, uri -> {
            var c = new FakeConnection(uri); c.status = 302; c.location = "https://127.0.0.1/feed"; return c;
        });
        assertThrows(IOException.class, () -> inseguro.fetch("https://8.8.8.8/feed"));
        var loop = new BoundedFeedHttpFetcher(validator, uri -> {
            var c = new FakeConnection(uri); c.status = 302; c.location = "/feed"; return c;
        });
        assertThrows(IOException.class, () -> loop.fetch("https://8.8.8.8/feed"));
        // corpo grande
        var grande = new BoundedFeedHttpFetcher(validator, uri -> {
            var c = new FakeConnection(uri);
            c.body = new byte[1_000_001];
            java.util.Arrays.fill(c.body, (byte) 'x');
            return c;
        });
        assertThrows(IOException.class, () -> grande.fetch("https://8.8.8.8/feed"));
    }

    @Test
    void validationServiceAndValidator() throws Exception {
        var linkValidator = new RssFeedLinkValidator();
        var parser = new RssFeedParser(linkValidator);
        var validator = new RssFeedValidator(linkValidator, parser);
        assertTrue(validator.isValidRssFeed(FEED, RSS));
        assertFalse(validator.isValidRssFeed("não-url", RSS));
        assertFalse(validator.isValidRssFeed(FEED, "<html></html>"));
        var service = new FeedUrlValidationService(linkValidator, url -> RSS, validator, parser);
        var resultado = service.validate(FEED);
        assertTrue(resultado.valid());
        assertEquals(2, resultado.itemCount());
        var invalido = new FeedUrlValidationService(linkValidator, url -> "<html></html>", validator, parser);
        var resultadoInvalido = invalido.validate(FEED);
        assertFalse(resultadoInvalido.valid());
        assertEquals(0, resultadoInvalido.itemCount());
        assertThrows(IllegalArgumentException.class, () -> service.validate("não-url"));
    }

    @Test
    void registryBranches() throws Exception {
        var linkValidator = new RssFeedLinkValidator();
        var parser = new RssFeedParser(linkValidator);
        var validator = new RssFeedValidator(linkValidator, parser);
        String[] documento = {RSS};
        FeedDocumentFetcher fetcher = url -> documento[0];
        var registry = new FeedRegistryService(linkValidator, fetcher, validator, parser);
        var summary = registry.register("HTTPS://EXAMPLE.ORG:443/feed.xml");
        assertEquals(2, summary.itemCount());
        // duplicado retorna existente (sem buscar de novo)
        documento[0] = "<html></html>";
        assertEquals(summary.id(), registry.register(FEED).id());
        documento[0] = RSS;
        assertEquals(1, registry.listFeeds().size());
        assertThrows(IllegalArgumentException.class, () -> registry.register("não-url"));
        assertThrows(IllegalArgumentException.class, () -> registry.refresh(UUID.randomUUID()));
        // refresh com item novo e duplicado
        documento[0] = RSS.replace("</channel>",
                "<item><title>C</title><link>https://example.org/c</link></item></channel>");
        var refresh = registry.refresh(summary.id());
        assertEquals(3, refresh.fetchedCount());
        assertEquals(1, refresh.newCount());
        assertEquals(3, refresh.totalCount());
        // listLinks filtros
        assertEquals(3, registry.listLinks(null, null, null).size());
        assertEquals(3, registry.listLinks(summary.id(), null, null).size());
        assertEquals(0, registry.listLinks(UUID.randomUUID(), null, null).size());
        assertEquals(1, registry.listLinks(null, Instant.parse("2026-11-01T00:00:00Z"), null).size());
        assertEquals(1, registry.listLinks(null, null, Instant.parse("2026-12-01T00:00:00Z")).size());
        assertEquals(0, registry.listLinks(null, Instant.parse("2027-01-01T00:00:00Z"), null).size());
        assertEquals(0, registry.listLinks(null, null, Instant.parse("2026-01-01T00:00:00Z")).size());
        // documento inválido no register/refresh
        documento[0] = "<html></html>";
        assertThrows(IOException.class, () -> registry.register("https://example.org/outro.xml"));
        assertThrows(IOException.class, () -> registry.refresh(summary.id()));
        // URL com porta/query/path vazio/IPv6
        documento[0] = RSS;
        assertNotNull(registry.register("http://example.org:80/feed.xml?x=1"));
        assertNotNull(registry.register("https://example.org:8443/feed.xml"));
        assertNotNull(registry.register("https://[2606:4700:4700::1111]/feed.xml"));
        assertNotNull(registry.register("https://example.org"));
        assertNotNull(registry.register("http://example.org/feed.xml"));
        assertTrue(registry.listFeeds().size() >= 2);
    }

    @Test
    void registryFullAndItemLimit() throws Exception {
        var linkValidator = new RssFeedLinkValidator();
        var parser = new RssFeedParser(linkValidator);
        var validator = new RssFeedValidator(linkValidator, parser);
        var registry = new FeedRegistryService(linkValidator, url -> RSS, validator, parser);
        for (int i = 0; i < 100; i++) {
            registry.register("https://example.org/feed" + i + ".xml");
        }
        assertThrows(IllegalStateException.class,
                () -> registry.register("https://example.org/feed100.xml"));
        // limite de itens por feed via refresh repetido com itens novos
        StringBuilder muitos = new StringBuilder("<rss version=\"2.0\"><channel>");
        for (int i = 0; i < 1000; i++) {
            muitos.append("<item><title>T").append(i).append("</title><link>https://example.org/")
                    .append(i).append("</link></item>");
        }
        muitos.append("</channel></rss>");
        String[] documento = {muitos.toString()};
        var registry2 = new FeedRegistryService(linkValidator, url -> documento[0], validator, parser);
        var summary = registry2.register(FEED);
        assertEquals(1000, summary.itemCount());
        documento[0] = RSS;
        var refresh = registry2.refresh(summary.id());
        assertEquals(1000, refresh.totalCount());
    }
}
