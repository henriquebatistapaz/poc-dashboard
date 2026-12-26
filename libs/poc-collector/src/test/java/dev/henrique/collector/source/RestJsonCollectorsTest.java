package dev.henrique.collector.source;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Sem TCP: o transporte é um FakeHttp em processo (mesmas respostas do servidor local antigo). */
class RestJsonCollectorsTest {
    private FakeHttp http;
    private String response;
    private int responseCode = 200;
    private String contentEncoding;
    private boolean delayResponse;

    @BeforeEach void startFake() {
        response = "[]";
        http = new FakeHttp(request -> {
            if (delayResponse) throw new HttpTimeoutException("timeout");
            byte[] body = response.getBytes(StandardCharsets.UTF_8);
            Map<String, List<String>> headers = Map.of("Content-Type", List.of("application/json"));
            if ("gzip".equals(contentEncoding)) {
                body = gzip(body);
                headers = Map.of("Content-Type", List.of("application/json"),
                        "Content-Encoding", List.of("gzip"));
            }
            return new FakeHttp.Reply(responseCode, body, headers);
        });
    }

    private String requestPath() {
        URI uri = http.lastRequest.uri();
        return uri.getRawPath() + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
    }
    private int requests() { return http.requests; }

    @Test void parsesAllSevenSourcesAndBuildsExpectedRequests() {
        response = """
                [{"id":"m1","content":"<p>Java <b>JDK 27</b> &amp; tests</p><script>alert(1)</script>","url":null,"uri":"https://mastodon.social/status/1","created_at":"2026-11-18T12:00:00Z"}]
                """;
        var mastodon = new MastodonCollector(endpoint("/mastodon"), http).collect("#java").getFirst();
        assertEquals("Java JDK 27 & tests", mastodon.title());
        assertEquals("https://mastodon.social/status/1", mastodon.link().toString());
        assertTrue(requestPath().startsWith("/mastodon/java?limit=40"));

        response = """
{"posts":[{"post":{"id":42,"name":"Lemmy post","url":null,"ap_id":"https://lemmy.world/post/42","published":"2026-11-18T12:00:00Z"}}]}
""";
        var lemmy = new LemmyCollector(endpoint("/lemmy"), http).collect("linux").getFirst();
        assertEquals("42", lemmy.sourceId());
        assertEquals("https://lemmy.world/post/42", lemmy.link().toString());
        assertTrue(requestPath().contains("q=linux"));

        response = """
[{"id":7,"title":"DEV article","url":"","canonical_url":"https://dev.to/a/7","published_at":"2026-11-18T12:00:00Z"}]
""";
        var devTo = new DevToCollector(endpoint("/devto"), http).collect("@alice").getFirst();
        assertEquals("DEV article", devTo.title());
        assertTrue(requestPath().contains("username=alice"));

        response = """
{"hits":[{"objectID":"hn-1","title":"HN title","url":null,"created_at":"2026-11-18T12:00:00Z"}]}
""";
        var hackerNews = new HackerNewsCollector(endpoint("/hn"), http).collect("java").getFirst();
        assertEquals("https://news.ycombinator.com/item?id=hn-1", hackerNews.link().toString());
        assertTrue(requestPath().contains("tags=story"));

        response = """
{"items":[{"question_id":42,"title":"Why &quot;Java&quot; &amp; C#?","link":"https://stackoverflow.com/q/42","creation_date":1795000000}]}
""";
        contentEncoding = "gzip";
        var stackExchange = new StackExchangeCollector(endpoint("/stack"), http).collect("java").getFirst();
        assertEquals("Why \"Java\" & C#?", stackExchange.title());
        assertEquals(1795000000L, stackExchange.publishedAt().getEpochSecond());

        contentEncoding = null;
        response = """
{"items":[{"id":9,"full_name":"team/project","description":"A repository","html_url":"https://github.com/team/project","updated_at":"2026-11-18T12:00:00Z"}]}
""";
        var github = new GitHubCollector(endpoint("/github"), http).collect("java").getFirst();
        assertEquals("team/project — A repository", github.title());
        assertTrue(requestPath().contains("sort=updated"));
        assertEquals("application/vnd.github+json", http.lastRequest.headers().firstValue("Accept").orElseThrow());

        response = """
[{"id":"tab-1","owner_username":"dev","slug":"post","title":"Java post","published_at":"2026-11-18T12:00:00Z"},{"id":"tab-2","owner_username":"dev","slug":"css","title":"CSS post"}]
""";
        var tabNews = new TabNewsCollector(endpoint("/tabnews"), http).collect("java");
        assertEquals(1, tabNews.size());
        assertEquals("https://www.tabnews.com.br/dev/post", tabNews.getFirst().link().toString());
        assertTrue(requestPath().contains("per_page=100"));
        assertEquals(7, requests());
    }

    @Test void parsesWikipediaGitLabAndLobstersUsingTheirPublicContracts() {
        response = """
                {"query":{"search":[{"pageid":42,"title":"Sistema solar","timestamp":"2026-11-18T12:00:00Z"}]}}
                """;
        var wikipedia = new WikipediaCollector(endpoint("/w/api.php"), http).collect("sistema solar").getFirst();
        assertEquals("42", wikipedia.sourceId());
        assertEquals("https://en.wikipedia.org/?curid=42", wikipedia.link().toString());
        assertTrue(requestPath().contains("action=query"));
        assertTrue(requestPath().contains("srsearch=sistema+solar"));

        response = """
                [{"id":7,"name_with_namespace":"grupo/projeto","web_url":"https://gitlab.com/grupo/projeto","last_activity_at":"2026-11-18T12:00:00Z"}]
                """;
        var gitlab = new GitLabCollector(endpoint("/api/v4/projects"), http).collect("spring boot").getFirst();
        assertEquals("7", gitlab.sourceId());
        assertEquals("grupo/projeto", gitlab.title());
        assertTrue(requestPath().contains("search=spring+boot"));
        assertTrue(requestPath().contains("per_page=30"));

        response = """
                [{"short_id":"abc123","title":"Discussão de teste","url":"https://example.test/story","created_at":"2026-11-18T12:00:00Z"}]
                """;
        var lobsters = new LobstersCollector(endpoint("/"), http).collect("hottest").getFirst();
        assertEquals("abc123", lobsters.sourceId());
        assertEquals("https://example.test/story", lobsters.link().toString());
        assertEquals("/hottest.json", requestPath());
        new LobstersCollector(endpoint("/"), http).collect("");
        assertEquals("/hottest.json", requestPath());
        new LobstersCollector(endpoint("/"), http).collect("java");
        assertEquals("/t/java.json", requestPath());
    }

    @Test void rejectsInvalidInputsBeforeSendingRequests() {
        assertThrows(IllegalArgumentException.class, () -> new MastodonCollector(endpoint("/mastodon"), http).collect("#"));
        assertThrows(IllegalArgumentException.class, () -> new DevToCollector(endpoint("/devto"), http).collect("@"));
        assertThrows(IllegalArgumentException.class, () -> new TabNewsCollector(endpoint("/tabnews"), http).collect("@bad/name"));
        assertThrows(IllegalArgumentException.class, () -> new WikipediaCollector(endpoint("/wiki"), http).collect("x".repeat(201)));
        assertThrows(IllegalArgumentException.class, () -> new GitLabCollector(endpoint("/gitlab"), http).collect("x".repeat(201)));
        assertThrows(IllegalArgumentException.class, () -> new LobstersCollector(endpoint("/lobsters"), http).collect("bad-tag"));
        assertThrows(IllegalArgumentException.class, () -> new LobstersCollector(endpoint("/lobsters"), http).collect("x".repeat(101)));
        assertEquals(0, requests());
    }

    @Test void rejectsOverlongInputAndNonOfficialHost() {
        assertThrows(IllegalArgumentException.class,
                () -> new GitHubCollector(endpoint("/github"), http).collect("x".repeat(201)));
        assertThrows(IllegalArgumentException.class,
                () -> new GitHubCollector(URI.create("https://attacker.example/search")).collect("java"));
        assertEquals(0, requests());
    }

    @Test void truncatesTitlesAfterHtmlCleanup() {
        response = "[{\"id\":\"m2\",\"content\":\"<p>" + "x".repeat(1_001)
                + "</p>\",\"url\":\"https://mastodon.social/status/2\"}]";
        var item = new MastodonCollector(endpoint("/mastodon"), http).collect("java").getFirst();
        assertEquals(1_000, item.title().length());
    }

    @Test void skipsDangerousItemsAndHandlesEmptyLists() {
        response = """
{"hits":[{"objectID":"bad","title":"Bad","url":"javascript:alert(1)"},{"objectID":"ok","title":"Good","url":"https://example.test/good"}]}
""";
        var items = new HackerNewsCollector(endpoint("/hn"), http).collect("safe");
        assertEquals(1, items.size());
        assertEquals("ok", items.getFirst().sourceId());
        response = "{" + "\"hits\":[]}";
        assertTrue(new HackerNewsCollector(endpoint("/hn"), http).collect("empty").isEmpty());
    }

    @Test void failsSafelyForHttpErrorsAndMalformedRootWithoutLeakingInputOrBody() {
        responseCode = 429;
        response = "rate limit: secret-term";
        SourceAccessException httpError = assertThrows(SourceAccessException.class,
                () -> new GitHubCollector(endpoint("/github"), http).collect("secret-term"));
        assertFalse(httpError.getMessage().contains("secret-term"));
        assertFalse(httpError.getMessage().contains("rate limit"));
        responseCode = 200;
        response = "{not-json";
        assertThrows(SourceAccessException.class,
                () -> new GitHubCollector(endpoint("/github"), http).collect("secret-term"));
        response = "{}";
        assertThrows(SourceAccessException.class,
                () -> new GitHubCollector(endpoint("/github"), http).collect("secret-term"));
    }

    @Test void timesOutSafelyWithoutLeakingTheSearchTerm() {
        delayResponse = true;
        SourceAccessException error = assertThrows(SourceAccessException.class,
                () -> new GitHubCollector(endpoint("/github"), http).collect("private-search-term"));
        assertFalse(error.getMessage().contains("private-search-term"));
    }

    @Test void enforcesDecompressedResponseLimit() {
        response = "x".repeat(RestJsonClient.MAX_RESPONSE_BYTES + 1);
        contentEncoding = "gzip";
        SourceAccessException error = assertThrows(SourceAccessException.class,
                () -> new GitHubCollector(endpoint("/github"), http).collect("large"));
        assertFalse(error.getMessage().contains("large"));
        contentEncoding = null;
        response = "x".repeat(RestJsonClient.MAX_RESPONSE_BYTES + 1);
        assertThrows(SourceAccessException.class,
                () -> new GitHubCollector(endpoint("/github"), http).collect("large"));
    }

    private URI endpoint(String path) { return URI.create("http://127.0.0.1:9" + path); }

    private static byte[] gzip(byte[] bytes) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(output)) { gzip.write(bytes); }
        return output.toByteArray();
    }
}
