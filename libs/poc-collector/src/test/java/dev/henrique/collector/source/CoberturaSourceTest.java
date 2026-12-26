package dev.henrique.collector.source;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.henrique.collector.feed.RssFeedParser;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Cobertura 100% das fontes: branches de parsing/validação não exercitados antes. */
class CoberturaSourceTest {
    private static final URI BASE = URI.create("http://127.0.0.1:9/api");

    private static FakeHttp json(String body) {
        return new FakeHttp(req -> FakeHttp.Reply.json(body));
    }

    @Test
    void restJsonSupportDirect() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> RestJsonSupport.requiredInput(null, 10, "X"));
        assertThrows(IllegalArgumentException.class, () -> RestJsonSupport.requiredInput("  ", 10, "X"));
        assertThrows(IllegalArgumentException.class, () -> RestJsonSupport.requiredInput("12345678901", 10, "X"));
        assertThrows(IllegalArgumentException.class, () -> RestJsonSupport.requiredInput("a\u0001b", 10, "X"));
        assertEquals("ok", RestJsonSupport.requiredInput(" ok ", 10, "X"));
        assertEquals("", RestJsonSupport.text(null));
        assertEquals("a & b \"d\" 'e' 'f' g A B",
                RestJsonSupport.text("<script>x</script><style>y</style><p>a &amp; b &lt; c &gt; &quot;d&quot; &apos;e&apos; &#39;f&#39;&nbsp;g &#65; &#x42;</p>"));
        assertEquals("", RestJsonSupport.text("&#xD800;"));
        assertEquals("", RestJsonSupport.text("&#1114112;"));
        assertEquals("", RestJsonSupport.text("&#999999999999;"));
        var mapper = new ObjectMapper();
        var node = mapper.readTree("{\"a\":null,\"b\":\"\",\"c\":\"valor\",\"d\":42}");
        assertNull(RestJsonSupport.value(null, "a"));
        assertNull(RestJsonSupport.value(node, "a"));
        assertNull(RestJsonSupport.value(node, "zzz"));
        assertEquals("42", RestJsonSupport.value(node, "d"));
        assertEquals("valor", RestJsonSupport.first(node, "a", "b", "c"));
        assertNull(RestJsonSupport.first(node, "a", "b"));
        assertNull(RestJsonSupport.instant(null));
        assertNull(RestJsonSupport.instant(" "));
        assertNull(RestJsonSupport.instant("ontem"));
        assertNotNull(RestJsonSupport.instant("2026-11-05T00:00:00Z"));
        assertNull(RestJsonSupport.safeUri());
        assertNull(RestJsonSupport.safeUri(null, " ", "x".repeat(2001)));
        assertNull(RestJsonSupport.safeUri("ftp://example.org/"));
        assertNull(RestJsonSupport.safeUri("https://user@example.org/"));
        assertNull(RestJsonSupport.safeUri("/relativo"));
        assertNull(RestJsonSupport.safeUri("http://exa mple.org/"));
        assertEquals("https://example.org/", RestJsonSupport.safeUri(" https://example.org/ ").toString());
        assertEquals("http://example.org/", RestJsonSupport.safeUri("http://example.org/").toString());
        assertNull(RestJsonSupport.cleanTitle(null));
        assertNull(RestJsonSupport.cleanTitle(" <b></b> "));
        assertEquals(1000, RestJsonSupport.cleanTitle("x".repeat(1500)).length());
        assertEquals("curto", RestJsonSupport.cleanTitle("curto"));
        assertThrows(SourceAccessException.class,
                () -> RestJsonSupport.items(mapper.readTree("[]"), "posts", CollectorSource.LEMMY, n -> null));
        // items shape errors e mapper null
        assertThrows(SourceAccessException.class,
                () -> RestJsonSupport.items(mapper.readTree("{}"), "posts", CollectorSource.LEMMY, n -> null));
        assertThrows(SourceAccessException.class,
                () -> RestJsonSupport.items(mapper.readTree("{\"posts\":{}}"), "posts", CollectorSource.LEMMY, n -> null));
        assertEquals(0, RestJsonSupport.items(mapper.readTree("[{},{}]"), null,
                CollectorSource.LEMMY, n -> null).size());
        // item validation
        URI link = URI.create("https://example.org/");
        assertNull(RestJsonSupport.item(CollectorSource.GITHUB, null, "t", link, null));
        assertNull(RestJsonSupport.item(CollectorSource.GITHUB, " ", "t", link, null));
        assertNull(RestJsonSupport.item(CollectorSource.GITHUB, "x".repeat(2001), "t", link, null));
        assertNull(RestJsonSupport.item(CollectorSource.GITHUB, "1", null, link, null));
        assertNull(RestJsonSupport.item(CollectorSource.GITHUB, "1", "t", null, null));
        assertNotNull(RestJsonSupport.item(CollectorSource.GITHUB, "1", "t", link, null));
        // appendQuery com e sem query existente
        assertTrue(RestJsonSupport.appendQuery(URI.create("https://e.org/a"), Map.of("q", "x y"))
                .toString().contains("?q=x+y"));
        assertTrue(RestJsonSupport.appendQuery(URI.create("https://e.org/a?z=1"), Map.of("q", "x"))
                .toString().contains("&q=x"));
    }

    @Test
    void restJsonClientValidationAndErrors() {
        var mapper = new ObjectMapper();
        assertThrows(IllegalArgumentException.class, () -> new RestJsonClient(null, json("[]"), mapper));
        assertThrows(IllegalArgumentException.class,
                () -> new RestJsonClient(URI.create("/sem-host"), json("[]"), mapper));
        assertThrows(IllegalArgumentException.class,
                () -> new RestJsonClient(URI.create("https://user@api.github.com/"), json("[]"), mapper));
        assertThrows(IllegalArgumentException.class,
                () -> new RestJsonClient(URI.create("https://example.org/"), json("[]"), mapper));
        assertThrows(IllegalArgumentException.class,
                () -> new RestJsonClient(URI.create("https://api.github.com:8443/"), json("[]"), mapper));
        assertThrows(IllegalArgumentException.class,
                () -> new RestJsonClient(URI.create("http://api.github.com/"), json("[]"), mapper));
        assertThrows(IllegalArgumentException.class,
                () -> new RestJsonClient(URI.create("http://127.0.0.1:0/"), json("[]"), mapper));
        // válidos: oficial https, porta 443, loopback variantes
        new RestJsonClient(URI.create("https://api.github.com/search"), json("[]"), mapper);
        new RestJsonClient(URI.create("https://api.github.com:443/search"), json("[]"), mapper);
        new RestJsonClient(URI.create("http://localhost:9/api"), json("[]"), mapper);
        new RestJsonClient(URI.create("http://[::1]:9/api"), json("[]"), mapper);
        var client = new RestJsonClient(BASE, json("{\"ok\":true}"), mapper);
        assertEquals(BASE, client.baseUri());
        assertTrue(client.get(BASE, Map.of("Accept", "application/json", "X-Teste", "1")).path("ok").asBoolean());
        assertThrows(SourceAccessException.class, () -> new RestJsonClient(BASE,
                new FakeHttp(req -> new FakeHttp.Reply(199, new byte[0], Map.of())), mapper).get(BASE, Map.of()));
        // status erro, json inválido, json escalar, null
        assertThrows(SourceAccessException.class, () -> new RestJsonClient(BASE,
                new FakeHttp(req -> new FakeHttp.Reply(500, new byte[0], Map.of())), mapper).get(BASE, Map.of()));
        assertThrows(SourceAccessException.class,
                () -> new RestJsonClient(BASE, json("oops"), mapper).get(BASE, Map.of()));
        assertThrows(SourceAccessException.class,
                () -> new RestJsonClient(BASE, json("42"), mapper).get(BASE, Map.of()));
        assertThrows(SourceAccessException.class,
                () -> new RestJsonClient(BASE, json("null"), mapper).get(BASE, Map.of()));
        assertThrows(SourceAccessException.class,
                () -> new RestJsonClient(BASE, json(""), mapper).get(BASE, Map.of()));
        // IOException e RuntimeException do transporte
        assertThrows(SourceAccessException.class, () -> new RestJsonClient(BASE,
                new FakeHttp(req -> { throw new java.io.IOException("rede"); }), mapper).get(BASE, Map.of()));
        assertThrows(SourceAccessException.class, () -> new RestJsonClient(BASE,
                new FakeHttp(req -> { throw new IllegalStateException("bug"); }), mapper).get(BASE, Map.of()));
        // interrompido restaura flag
        var interrompido = new RestJsonClient(BASE,
                new FakeHttp(req -> { throw new InterruptedException("pare"); }), mapper);
        assertThrows(SourceAccessException.class, () -> interrompido.get(BASE, Map.of()));
        assertTrue(Thread.interrupted());
        // resposta maior que o limite
        byte[] grande = new byte[RestJsonClient.MAX_RESPONSE_BYTES + 1];
        java.util.Arrays.fill(grande, (byte) ' ');
        assertThrows(SourceAccessException.class, () -> new RestJsonClient(BASE,
                new FakeHttp(req -> new FakeHttp.Reply(200, grande, Map.of())), mapper).get(BASE, Map.of()));
        // gzip válido e gzip corrompido
        byte[] gz = gzip("{\"ok\":true}");
        var gzClient = new RestJsonClient(BASE, new FakeHttp(req -> new FakeHttp.Reply(200, gz,
                Map.of("Content-Encoding", List.of("gzip")))), mapper);
        assertTrue(gzClient.get(BASE, Map.of()).path("ok").asBoolean());
        assertThrows(SourceAccessException.class, () -> new RestJsonClient(BASE,
                new FakeHttp(req -> new FakeHttp.Reply(200, "nao-gzip".getBytes(StandardCharsets.UTF_8),
                        Map.of("Content-Encoding", List.of("GZIP")))), mapper).get(BASE, Map.of()));
        // content-encoding não-gzip
        var plain = new RestJsonClient(BASE, new FakeHttp(req -> new FakeHttp.Reply(200,
                "{\"ok\":true}".getBytes(StandardCharsets.UTF_8),
                Map.of("Content-Encoding", List.of("identity")))), mapper);
        assertTrue(plain.get(BASE, Map.of()).path("ok").asBoolean());
    }

    private static byte[] gzip(String texto) {
        var out = new java.io.ByteArrayOutputStream();
        try (var gz = new java.util.zip.GZIPOutputStream(out)) {
            gz.write(texto.getBytes(StandardCharsets.UTF_8));
        } catch (java.io.IOException e) { throw new IllegalStateException(e); }
        return out.toByteArray();
    }

    @Test
    void collectorsBranchVariants() {
        // Mastodon: com #, inválida, spoiler fallback, uri fallback
        var mastodon = new MastodonCollector(BASE, json(
                "[{\"id\":\"1\",\"content\":\"\",\"spoiler_text\":\"Aviso\",\"uri\":\"https://m.social/1\"},"
                        + "{\"id\":\"2\",\"content\":\"<p>Oi</p>\",\"url\":\"https://m.social/2\"}]"));
        assertEquals(2, mastodon.collect("#cidade").size());
        assertEquals(2, mastodon.collect("cidade").size());
        assertThrows(IllegalArgumentException.class, () -> mastodon.collect("#!"));
        new MastodonCollector();
        new MastodonCollector(URI.create("https://mastodon.social/api/v1/timelines/tag"));

        var lemmy = new LemmyCollector(BASE, json(
                "{\"posts\":[{\"post\":{\"id\":1,\"name\":\"T\",\"ap_id\":\"https://lemmy.world/post/1\"}}]}"));
        assertEquals(1, lemmy.collect("cidade").size());
        new LemmyCollector(); new LemmyCollector(URI.create("https://lemmy.world/api/v3/search"));

        var devto = new DevToCollector(BASE, json(
                "[{\"id\":1,\"title\":\"T\",\"canonical_url\":\"https://dev.to/a\"}]"));
        assertEquals(1, devto.collect("@usuario").size());
        assertEquals(1, devto.collect("tag").size());
        assertThrows(IllegalArgumentException.class, () -> devto.collect("@!"));
        new DevToCollector(); new DevToCollector(URI.create("https://dev.to/api/articles"));

        var hn = new HackerNewsCollector(BASE, json(
                "{\"hits\":[{\"objectID\":\"7\",\"title\":\"Sem url\"},{\"title\":\"Sem id nem url\"}]}"));
        var hnItems = hn.collect("cidade");
        assertEquals(1, hnItems.size());
        assertTrue(hnItems.getFirst().link().toString().contains("item?id=7"));
        new HackerNewsCollector(); new HackerNewsCollector(URI.create("https://hn.algolia.com/api/v1/search"));

        var stack = new StackExchangeCollector(BASE, json(
                "{\"items\":[{\"question_id\":1,\"title\":\"A\",\"link\":\"https://so/q/1\",\"creation_date\":1700000000},"
                        + "{\"question_id\":2,\"title\":\"B\",\"link\":\"https://so/q/2\",\"creation_date\":\"ontem\"},"
                        + "{\"question_id\":3,\"title\":\"C\",\"link\":\"https://so/q/3\",\"creation_date\":999999999999999999}]}"));
        var stackItems = stack.collect("java");
        assertEquals(3, stackItems.size());
        assertNotNull(stackItems.get(0).publishedAt());
        assertNull(stackItems.get(1).publishedAt());
        new StackExchangeCollector(); new StackExchangeCollector(URI.create("https://api.stackexchange.com/2.3/search"));

        var github = new GitHubCollector(BASE, json(
                "{\"items\":[{\"id\":1,\"full_name\":\"org/repo\",\"html_url\":\"https://github.com/org/repo\"},"
                        + "{\"id\":2,\"description\":\"só descrição\",\"html_url\":\"https://github.com/x\"},"
                        + "{\"id\":3,\"full_name\":\"org/outro\",\"description\":\"desc\",\"html_url\":\"https://github.com/org/outro\"}]}"));
        var ghItems = github.collect("java");
        assertEquals(2, ghItems.size());
        assertEquals("org/repo", ghItems.get(0).title());
        assertTrue(ghItems.get(1).title().contains("desc"));
        new GitHubCollector(); new GitHubCollector(URI.create("https://api.github.com/search/repositories"));

        var wiki = new WikipediaCollector(BASE, json(
                "{\"query\":{\"search\":[{\"pageid\":5,\"title\":\"Cidade\"},{\"title\":\"Sem id\"}]}}"));
        var wikiItems = wiki.collect("cidade");
        assertEquals(1, wikiItems.size());
        assertTrue(wikiItems.getFirst().link().toString().contains("en.wikipedia.org"));
        var wikiPt = new WikipediaCollector(URI.create("https://pt.wikipedia.org/w/api.php"),
                json("{\"query\":{\"search\":[{\"pageid\":5,\"title\":\"Cidade\"}]}}"));
        assertTrue(wikiPt.collect("cidade").getFirst().link().toString().contains("pt.wikipedia.org"));
        assertThrows(SourceAccessException.class,
                () -> new WikipediaCollector(BASE, json("{\"query\":{}}")).collect("x"));
        new WikipediaCollector(); new WikipediaCollector(URI.create("https://en.wikipedia.org/w/api.php"));

        var gitlab = new GitLabCollector(BASE, json(
                "[{\"id\":1,\"name\":\"proj\",\"web_url\":\"https://gitlab.com/p\"}]"));
        assertEquals(1, gitlab.collect("java").size());
        new GitLabCollector(); new GitLabCollector(URI.create("https://gitlab.com/api/v4/projects"));

        var lobsters = new LobstersCollector(BASE, json(
                "[{\"short_id\":\"a1\",\"title\":\"T\",\"comments_url\":\"https://lobste.rs/s/a1\"}]"));
        assertEquals(1, lobsters.collect(null).size());
        assertEquals(1, lobsters.collect(" ").size());
        assertEquals(1, lobsters.collect("hottest").size());
        assertEquals(1, lobsters.collect("java").size());
        assertThrows(IllegalArgumentException.class, () -> lobsters.collect("java-1"));
        new LobstersCollector(); new LobstersCollector(URI.create("https://lobste.rs"));

        var tabnews = new TabNewsCollector(BASE, json(
                "[{\"id\":\"1\",\"title\":\"Cidade verde\",\"owner_username\":\"ana\",\"slug\":\"cidade-verde\"},"
                        + "{\"id\":\"2\",\"title\":\"Outro\",\"owner_username\":\"ana\"},"
                        + "{\"id\":\"3\",\"title\":\"Cidade azul\",\"owner_username\":\"a b\",\"slug\":\"x\"},"
                        + "{\"id\":\"4\",\"title\":\"Cidade rosa\",\"owner_username\":\"ana\",\"slug\":\"a b\"}]"));
        assertEquals(1, tabnews.collect("@ana").size());
        assertEquals(1, tabnews.collect("relevant").size());
        assertEquals(1, tabnews.collect("new").size());
        assertEquals(1, tabnews.collect("old").size());
        assertEquals(1, tabnews.collect("cidade").size());
        assertEquals(0, tabnews.collect("inexistente").size());
        assertThrows(IllegalArgumentException.class, () -> tabnews.collect("@!"));
        var tabnewsLongo = new TabNewsCollector(BASE, json(
                "[{\"id\":\"1\",\"title\":\"T\",\"owner_username\":\"" + "a".repeat(40)
                        + "\",\"slug\":\"ok\"},{\"id\":\"2\",\"title\":\"T\",\"owner_username\":\"ana\",\"slug\":\""
                        + "b".repeat(201) + "\"}]"));
        assertEquals(0, tabnewsLongo.collect("relevant").size());
        var tabnewsVazio = new TabNewsCollector(BASE, json(
                "[{\"id\":\"1\",\"title\":\"T\",\"owner_username\":\"\",\"slug\":\"ok\"},"
                        + "{\"id\":\"2\",\"title\":\"T\",\"owner_username\":\"ana\",\"slug\":\"\"}]"));
        assertEquals(0, tabnewsVazio.collect("relevant").size());
        var tabnewsSemOwner = new TabNewsCollector(BASE, json(
                "[{\"id\":\"1\",\"title\":\"T\",\"slug\":\"ok\"}]"));
        assertEquals(0, tabnewsSemOwner.collect("relevant").size());
        new TabNewsCollector(); new TabNewsCollector(URI.create("https://www.tabnews.com.br/api/v1/contents"));
    }

    @Test
    void googleNewsAndWordPressValidation() {
        String rss = "<rss><channel><item><title>T</title><link>https://e.org/1</link></item></channel></rss>";
        var parser = new RssFeedParser();
        var google = new GoogleNewsCollector(uri -> rss.getBytes(StandardCharsets.UTF_8), parser);
        assertEquals(1, google.collect("cidade").size());
        assertTrue(google.feedUri("cidade verde").toString().contains("q=cidade+verde"));
        assertThrows(IllegalArgumentException.class, () -> google.collect(null));
        assertThrows(IllegalArgumentException.class, () -> google.collect(" "));
        assertThrows(IllegalArgumentException.class, () -> google.collect("x".repeat(201)));
        assertThrows(IllegalArgumentException.class, () -> google.feedUri(null));
        assertThrows(IllegalArgumentException.class, () -> google.feedUri(" "));
        assertThrows(IllegalArgumentException.class, () -> google.feedUri("x".repeat(201)));
        var custom = new GoogleNewsCollector(uri -> rss.getBytes(StandardCharsets.UTF_8), parser,
                "pt-BR", "BR", "BR:pt");
        assertTrue(custom.feedUri("cidade").toString().contains("hl=pt-BR"));
        assertThrows(IllegalArgumentException.class,
                () -> new GoogleNewsCollector(uri -> rss.getBytes(StandardCharsets.UTF_8), parser, null, "BR", "BR:pt"));
        assertThrows(IllegalArgumentException.class,
                () -> new GoogleNewsCollector(uri -> rss.getBytes(StandardCharsets.UTF_8), parser, "pt", "Brasil", "BR:pt"));
        assertThrows(IllegalArgumentException.class,
                () -> new GoogleNewsCollector(uri -> rss.getBytes(StandardCharsets.UTF_8), parser, "pt", "BR", "BR-pt"));

        var wp = new WordPressFeedCollector(uri -> rss.getBytes(StandardCharsets.UTF_8), parser);
        assertEquals("https://wordpress.com/tag/cidade-verde/feed/", wp.feedUri("Cidade Verde!").toString());
        assertThrows(IllegalArgumentException.class, () -> wp.feedUri(null));
        assertThrows(IllegalArgumentException.class, () -> wp.feedUri(" "));
        assertThrows(IllegalArgumentException.class, () -> wp.feedUri("x".repeat(201)));
        assertThrows(IllegalArgumentException.class, () -> wp.feedUri("!!!"));
        assertEquals(1, wp.collect("cidade").size());
    }

    @Test
    void collectorServiceBranches() {
        var registry = new SourceRegistry();
        var service = new CollectorService(registry, null, null);
        assertEquals(registry.all(), service.sources());
        assertThrows(SourceAccessException.class, () -> service.collect(CollectorSource.ISSUU, "x"));
        registry.register(CollectorSource.ISSUU, CapabilityStatus.UNVERIFIED, "sem prova");
        assertThrows(SourceAccessException.class, () -> service.collect(CollectorSource.ISSUU, "x"));
        registry.register(CollectorSource.ISSUU, CapabilityStatus.AVAILABLE, "ok");
        assertThrows(SourceAccessException.class, () -> service.collect(CollectorSource.ISSUU, "x"));
        // construtores alternativos
        new CollectorService(new SourceRegistry(), null, null,
                new MastodonCollector(), new LemmyCollector(), new DevToCollector(), new HackerNewsCollector(),
                new StackExchangeCollector(), new GitHubCollector(), new TabNewsCollector());
        new CollectorService(new SourceRegistry(), null, null,
                new MastodonCollector(), new LemmyCollector(), new DevToCollector(), new HackerNewsCollector(),
                new StackExchangeCollector(), new GitHubCollector(), new TabNewsCollector(),
                new WikipediaCollector(), new GitLabCollector(), new LobstersCollector());
    }

    @Test
    void publicHttpsPolicyExhaustiveBranches() throws Exception {
        // varre combinações para exercitar os dois lados de cada condição de faixa
        for (int a : new int[]{0, 8, 10, 100, 127, 169, 172, 192, 198, 203, 223, 224}) {
            for (int b : new int[]{0, 2, 16, 18, 19, 31, 32, 51, 63, 64, 88, 99, 113, 127, 128, 168, 254}) {
                for (int c : new int[]{0, 1, 2, 99, 113}) {
                    PublicHttpsFeedUrlPolicy.isPublic(InetAddress.getByAddress(
                            new byte[]{(byte) a, (byte) b, (byte) c, 1}));
                }
            }
        }
        for (int first : new int[]{0x00, 0x20, 0x26, 0x3f, 0xfe}) {
            for (int second : new int[]{0x00, 0x01, 0x02, 0x64, 0xff}) {
                for (int third : new int[]{0x00, 0x01, 0x0d, 0x10, 0xff}) {
                    for (int fourth : new int[]{0x00, 0x01, 0x9b, 0xb8}) {
                        for (int fifth : new int[]{0, 1}) {
                            for (int sixth : new int[]{0, 1, 2}) {
                                byte[] bytes = new byte[16];
                                bytes[0] = (byte) first; bytes[1] = (byte) second;
                                bytes[2] = (byte) third; bytes[3] = (byte) fourth;
                                bytes[4] = (byte) fifth; bytes[5] = (byte) sixth;
                                PublicHttpsFeedUrlPolicy.isPublic(InetAddress.getByAddress(bytes));
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    void publicHttpsPolicyBranches() throws Exception {
        DnsResolver publico = host -> new InetAddress[]{InetAddress.getByName("8.8.8.8")};
        var policy = new PublicHttpsFeedUrlPolicy(publico);
        assertEquals("https://example.org/feed", policy.validate(" https://example.org/feed ").toString());
        assertEquals("https://example.org:443/feed", policy.validate("https://example.org:443/feed").toString());
        assertThrows(IllegalArgumentException.class, () -> policy.validate(null));
        assertThrows(IllegalArgumentException.class, () -> policy.validate(" "));
        assertThrows(IllegalArgumentException.class, () -> policy.validate("https://e.org/" + "x".repeat(2048)));
        assertThrows(IllegalArgumentException.class, () -> policy.validate("https://exa mple.org/"));
        assertThrows(IllegalArgumentException.class, () -> policy.validate("http://example.org/"));
        assertThrows(IllegalArgumentException.class, () -> policy.validate("https:///sem-host"));
        assertThrows(IllegalArgumentException.class, () -> policy.validate("https://user@example.org/"));
        assertThrows(IllegalArgumentException.class, () -> policy.validate("https://example.org/#frag"));
        assertThrows(IllegalArgumentException.class, () -> policy.validate("https://example.org:8443/"));
        assertThrows(IllegalArgumentException.class, () -> policy.validate("https://localhost/"));
        assertThrows(IllegalArgumentException.class, () -> policy.validate("https://app.localhost/"));
        assertThrows(IllegalArgumentException.class, () -> policy.validate("https://app.local/"));
        var semDns = new PublicHttpsFeedUrlPolicy(host -> { throw new java.net.UnknownHostException("nx"); });
        assertThrows(IllegalArgumentException.class, () -> semDns.validate("https://example.org/"));
        assertThrows(IllegalArgumentException.class,
                () -> new PublicHttpsFeedUrlPolicy().validate("https://127.0.0.1/feed"));
        // resolvePublicAddresses
        assertThrows(java.net.UnknownHostException.class,
                () -> PublicHttpsFeedUrlPolicy.resolvePublicAddresses("x", host -> new InetAddress[0]));
        assertThrows(java.net.UnknownHostException.class, () -> PublicHttpsFeedUrlPolicy
                .resolvePublicAddresses("x", host -> new InetAddress[]{InetAddress.getByName("127.0.0.1")}));
        assertEquals(1, PublicHttpsFeedUrlPolicy.resolvePublicAddresses("x", publico).length);
        // isPublic IPv4: cada faixa reservada e pública
        for (String ip : List.of("0.1.2.3", "10.0.0.1", "127.0.0.1", "224.0.0.1", "100.64.0.1",
                "100.127.0.1", "169.254.0.1", "172.16.0.1", "172.31.0.1", "192.0.0.1", "192.0.2.1",
                "192.168.0.1", "198.18.0.1", "198.19.0.1", "198.51.0.1", "192.88.99.1", "203.0.113.1",
                "0.0.0.0", "169.254.1.1", "255.255.255.255")) {
            assertFalse(PublicHttpsFeedUrlPolicy.isPublic(InetAddress.getByName(ip)), ip);
        }
        for (String ip : List.of("8.8.8.8", "169.253.0.1", "192.169.0.1", "100.63.0.1", "100.128.0.1", "172.15.0.1", "172.32.0.1",
                "192.0.1.1", "192.88.98.1", "198.20.0.1", "203.0.114.1", "223.255.255.1")) {
            assertTrue(PublicHttpsFeedUrlPolicy.isPublic(InetAddress.getByName(ip)), ip);
        }
        // isPublic IPv6
        for (String ip : List.of("::1", "fe80::1", "fd00::1", "ff02::1", "2001::1", "2001:db8::1",
                "2002::1", "3fff::1", "64:ff9b::1", "64:ff9b:1::1", "64:ff9b:2::1", "64:ff9b:100::1", "100::1")) {
            assertFalse(PublicHttpsFeedUrlPolicy.isPublic(InetAddress.getByName(ip)), ip);
        }
        for (String ip : List.of("2606:4700:4700::1111", "2001:4860:4860::8888", "3fff:1000::1",
                "2001:db9::1", "2003::1", "3ffe::1")) {
            assertTrue(PublicHttpsFeedUrlPolicy.isPublic(InetAddress.getByName(ip)), ip);
        }
    }
}
