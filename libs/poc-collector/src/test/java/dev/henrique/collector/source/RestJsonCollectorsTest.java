package dev.henrique.collector.source;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RestJsonCollectorsTest {
    // Transporte em processo (FakeHttpClient): mesmas respostas/asserts do
    // servidor local anterior, sem TCP.
    private FakeHttpClient http;

    @BeforeEach void resetFake() {
        http = new FakeHttpClient();
    }

    @Test void parsesAllTenPublicRestSourcesAndBuildsExpectedRequests() {
        http.response = """
                [{"id":"m1","content":"<p>Java <b>JDK 27</b> &amp; tests</p><script>alert(1)</script>","url":null,"uri":"https://mastodon.social/status/1","created_at":"2026-11-18T12:00:00Z"}]
                """;
        var mastodon = new MastodonCollector(http.client(endpoint("/mastodon"))).collect("#java").getFirst();
        assertEquals("Java JDK 27 & tests", mastodon.title());
        assertEquals("https://mastodon.social/status/1", mastodon.link().toString());
        assertTrue(http.requestPath.startsWith("/mastodon/java?limit=40"));

        http.response = """
{"posts":[{"post":{"id":42,"name":"Lemmy post","url":null,"ap_id":"https://lemmy.world/post/42","published":"2026-11-18T12:00:00Z"}}]}
""";
        var lemmy = new LemmyCollector(http.client(endpoint("/lemmy"))).collect("linux").getFirst();
        assertEquals("42", lemmy.sourceId());
        assertEquals("https://lemmy.world/post/42", lemmy.link().toString());
        assertTrue(http.requestPath.contains("q=linux"));

        http.response = """
[{"id":7,"title":"DEV article","url":"","canonical_url":"https://dev.to/a/7","published_at":"2026-11-18T12:00:00Z"}]
""";
        var devTo = new DevToCollector(http.client(endpoint("/devto"))).collect("@alice").getFirst();
        assertEquals("DEV article", devTo.title());
        assertTrue(http.requestPath.contains("username=alice"));

        http.response = """
{"hits":[{"objectID":"hn-1","title":"HN title","url":null,"created_at":"2026-11-18T12:00:00Z"}]}
""";
        var hackerNews = new HackerNewsCollector(http.client(endpoint("/hn"))).collect("java").getFirst();
        assertEquals("https://news.ycombinator.com/item?id=hn-1", hackerNews.link().toString());
        assertTrue(http.requestPath.contains("tags=story"));

        http.response = """
{"items":[{"question_id":42,"title":"Why &quot;Java&quot; &amp; C#?","link":"https://stackoverflow.com/q/42","creation_date":1795000000}]}
""";
        http.contentEncoding = "gzip";
        var stackExchange = new StackExchangeCollector(http.client(endpoint("/stack"))).collect("java").getFirst();
        assertEquals("Why \"Java\" & C#?", stackExchange.title());
        assertEquals(1795000000L, stackExchange.publishedAt().getEpochSecond());

        http.contentEncoding = null;
        http.response = """
{"items":[{"id":9,"full_name":"team/project","description":"A repository","html_url":"https://github.com/team/project","updated_at":"2026-11-18T12:00:00Z"}]}
""";
        var github = new GitHubCollector(http.client(endpoint("/github"))).collect("java").getFirst();
        assertEquals("team/project — A repository", github.title());
        assertTrue(http.requestPath.contains("sort=updated"));
        assertEquals("application/vnd.github+json", serverRequestHeader("/github"));

        http.response = """
[{"id":"tab-1","owner_username":"dev","slug":"post","title":"Java post","published_at":"2026-11-18T12:00:00Z"},{"id":"tab-2","owner_username":"dev","slug":"css","title":"CSS post"}]
""";
        var tabNews = new TabNewsCollector(http.client(endpoint("/tabnews"))).collect("java");
        assertEquals(1, tabNews.size());
        assertEquals("https://www.tabnews.com.br/dev/post", tabNews.getFirst().link().toString());
        assertTrue(http.requestPath.contains("per_page=100"));

        http.response = """
{"query":{"search":[{"pageid":123,"title":"Java &amp; JVM","timestamp":"2026-11-18T12:00:00Z"}]}}
""";
        var wikipedia = new WikipediaCollector(http.client(endpoint("/wikipedia"))).collect("java").getFirst();
        assertEquals("123", wikipedia.sourceId());
        assertEquals("Java & JVM", wikipedia.title());
        assertEquals("https://en.wikipedia.org/?curid=123", wikipedia.link().toString());
        assertTrue(http.requestPath.contains("srsearch=java"));

        http.response = """
[{"id":456,"name":"Linux Kernel","name_with_namespace":"torvalds / Linux Kernel","description":"Core OS","web_url":"https://gitlab.com/torvalds/linux","last_activity_at":"2026-11-18T12:00:00Z"}]
""";
        var gitlab = new GitLabCollector(http.client(endpoint("/gitlab"))).collect("linux").getFirst();
        assertEquals("456", gitlab.sourceId());
        assertEquals("torvalds / Linux Kernel", gitlab.title());
        assertEquals("https://gitlab.com/torvalds/linux", gitlab.link().toString());
        assertTrue(http.requestPath.contains("search=linux"));

        http.response = """
                [{"id":457,"name":"Linux Kernel","description":"Core OS","web_url":"https://gitlab.com/torvalds/linux"}]
                """;
        var gitlabFallback = new GitLabCollector(http.client(endpoint("/gitlab"))).collect("linux").getFirst();
        assertEquals("Linux Kernel — Core OS", gitlabFallback.title());

        http.response = """
[{"short_id":"lob1","title":"Lobsters discussion","url":"https://example.org/article","comments_url":"https://lobste.rs/s/lob1","created_at":"2026-11-18T12:00:00Z"}]
""";
        var lobsters = new LobstersCollector(http.client(endpoint("/lobsters"))).collect("rust").getFirst();
        assertEquals("lob1", lobsters.sourceId());
        assertEquals("Lobsters discussion", lobsters.title());
        assertEquals("https://example.org/article", lobsters.link().toString());
        assertTrue(http.requestPath.contains("/t/rust.json"));

        assertEquals(11, http.requests.get());
    }

    @Test void rejectsInvalidInputsBeforeSendingRequests() {
        assertThrows(IllegalArgumentException.class, () -> new MastodonCollector(http.client(endpoint("/mastodon"))).collect("#"));
        assertThrows(IllegalArgumentException.class, () -> new DevToCollector(http.client(endpoint("/devto"))).collect("@"));
        assertThrows(IllegalArgumentException.class, () -> new TabNewsCollector(http.client(endpoint("/tabnews"))).collect("@bad/name"));
        assertThrows(IllegalArgumentException.class, () -> new WikipediaCollector(http.client(endpoint("/wiki"))).collect(" "));
        assertThrows(IllegalArgumentException.class, () -> new GitLabCollector(http.client(endpoint("/gitlab"))).collect(" "));
        assertThrows(IllegalArgumentException.class, () -> new LobstersCollector(http.client(endpoint("/lobsters"))).collect("tag-with-hyphen"));
        assertEquals(0, http.requests.get());
    }

    @Test void rejectsOverlongInputAndNonOfficialHost() {
        assertThrows(IllegalArgumentException.class,
                () -> new GitHubCollector(http.client(endpoint("/github"))).collect("x".repeat(201)));
        assertThrows(IllegalArgumentException.class,
                () -> new GitHubCollector(URI.create("https://attacker.example/search")).collect("java"));
        assertThrows(IllegalArgumentException.class, () -> new WikipediaCollector(http.client(endpoint("/wiki"))).collect("x".repeat(201)));
        assertThrows(IllegalArgumentException.class, () -> new GitLabCollector(http.client(endpoint("/gitlab"))).collect("x".repeat(201)));
        assertThrows(IllegalArgumentException.class, () -> new LobstersCollector(http.client(endpoint("/lobsters"))).collect("x".repeat(101)));
        assertEquals(0, http.requests.get());
    }

    @Test void acceptsMinimumAndMaximumInputsForNewSources() {
        http.response = "{\"query\":{\"search\":[]}}";
        assertTrue(new WikipediaCollector(http.client(endpoint("/wiki"))).collect("x").isEmpty());
        assertTrue(new WikipediaCollector(http.client(endpoint("/wiki"))).collect("x".repeat(200)).isEmpty());
        http.response = "[]";
        assertTrue(new GitLabCollector(http.client(endpoint("/gitlab"))).collect("x").isEmpty());
        assertTrue(new GitLabCollector(http.client(endpoint("/gitlab"))).collect("x".repeat(200)).isEmpty());
        assertTrue(new LobstersCollector(http.client(endpoint("/"))).collect("").isEmpty());
        assertTrue(http.requestPath.contains("/hottest.json"));
        assertTrue(new LobstersCollector(http.client(endpoint("/"))).collect("hottest").isEmpty());
        assertTrue(new LobstersCollector(http.client(endpoint("/"))).collect("a").isEmpty());
        assertTrue(new LobstersCollector(http.client(endpoint("/"))).collect("a".repeat(100)).isEmpty());
        assertEquals(8, http.requests.get());
    }

    @Test void truncatesTitlesAfterHtmlCleanup() {
        http.response = "[{\"id\":\"m2\",\"content\":\"<p>" + "x".repeat(1_001)
                + "</p>\",\"url\":\"https://mastodon.social/status/2\"}]";
        var item = new MastodonCollector(http.client(endpoint("/mastodon"))).collect("java").getFirst();
        assertEquals(1_000, item.title().length());
    }

    @Test void skipsDangerousItemsAndHandlesEmptyLists() {
        http.response = """
{"hits":[{"objectID":"bad","title":"Bad","url":"javascript:alert(1)"},{"objectID":"ok","title":"Good","url":"https://example.test/good"}]}
""";
        var items = new HackerNewsCollector(http.client(endpoint("/hn"))).collect("safe");
        assertEquals(1, items.size());
        assertEquals("ok", items.getFirst().sourceId());
        http.response = "{" + "\"hits\":[]}";
        assertTrue(new HackerNewsCollector(http.client(endpoint("/hn"))).collect("empty").isEmpty());
    }

    @Test void skipsMalformedItemsAndHandlesEmptyResponsesForNewSources() {
        http.response = "[]";
        assertTrue(new GitLabCollector(http.client(endpoint("/gitlab"))).collect("java").isEmpty());
        assertTrue(new LobstersCollector(http.client(endpoint("/"))).collect("hottest").isEmpty());
        http.response = """
                [{"short_id":"safe1","title":"<script>alert(1)</script>Safe title","url":"https://example.test/story"},
                 {"short_id":"unsafe","title":"Unsafe","url":"javascript:alert(1)"},
                 {"short_id":null,"title":null,"url":"data:text/html,boom"}]
                """;
        var items = new LobstersCollector(http.client(endpoint("/"))).collect("hottest");
        assertEquals(1, items.size());
        assertEquals("Safe title", items.getFirst().title());
        assertEquals("https://example.test/story", items.getFirst().link().toString());
    }

    @Test void failsSafelyForHttpErrorsAndMalformedRootWithoutLeakingInputOrBody() {
        http.response = "upstream body private-search-term";
        for (int status : new int[]{401, 403, 404, 429, 500}) {
            http.responseCode = status;
            SourceAccessException httpError = assertThrows(SourceAccessException.class,
                    () -> new GitLabCollector(http.client(endpoint("/gitlab"))).collect("private-search-term"));
            assertFalse(httpError.getMessage().contains("private-search-term"));
            assertFalse(httpError.getMessage().contains("upstream body"));
        }
        http.responseCode = 200;
        http.response = "{not-json";
        assertThrows(SourceAccessException.class,
                () -> new GitHubCollector(http.client(endpoint("/github"))).collect("secret-term"));
        http.response = "{}";
        assertThrows(SourceAccessException.class,
                () -> new GitHubCollector(http.client(endpoint("/github"))).collect("secret-term"));
    }

    @Test void timesOutSafelyWithoutLeakingTheSearchTerm() {
        http.delayResponse = true;
        SourceAccessException error = assertThrows(SourceAccessException.class,
                () -> new GitHubCollector(http.client(endpoint("/github"))).collect("private-search-term"));
        assertFalse(error.getMessage().contains("private-search-term"));
    }

    @Test void enforcesDecompressedResponseLimit() {
        http.response = "x".repeat(RestJsonClient.MAX_RESPONSE_BYTES + 1);
        http.contentEncoding = "gzip";
        SourceAccessException error = assertThrows(SourceAccessException.class,
                () -> new GitHubCollector(http.client(endpoint("/github"))).collect("large"));
        assertFalse(error.getMessage().contains("large"));
        http.contentEncoding = null;
        http.response = "x".repeat(RestJsonClient.MAX_RESPONSE_BYTES + 1);
        assertThrows(SourceAccessException.class,
                () -> new GitHubCollector(http.client(endpoint("/github"))).collect("large"));
    }

    private URI endpoint(String path) { return URI.create("http://127.0.0.1:18080" + path); }

    private String serverRequestHeader(String path) {
        return http.acceptHeader;
    }
}
