package dev.henrique.rsscollector.application;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class RssFeedLinkValidatorTest {
    private final RssFeedLinkValidator validator = new RssFeedLinkValidator();

    @Test
    void acceptsAbsolutePublicHttpsUrlsOnly() {
        assertTrue(validator.isValidFeedUrl("https://feeds.example.org/news.xml"));
        assertFalse(validator.isValidFeedUrl("http://example.org/rss")); // https-only
    }

    @Test
    void rejectsMissingMalformedOrUnsupportedUrls() {
        assertFalse(validator.isValidFeedUrl(null));
        assertFalse(validator.isValidFeedUrl("  "));
        assertFalse(validator.isValidFeedUrl("not a url"));
        assertFalse(validator.isValidFeedUrl("ftp://example.org/feed.xml"));
        assertFalse(validator.isValidFeedUrl("https:///feed.xml"));
    }

    @Test
    void rejectsCredentialsFragmentsAndNonPublicHosts() {
        assertFalse(validator.isValidFeedUrl("https://user:secret@example.org/feed.xml"));
        assertFalse(validator.isValidFeedUrl("https://example.org/feed.xml#latest"));
        assertFalse(validator.isValidFeedUrl("http://localhost/feed.xml"));
        assertFalse(validator.isValidFeedUrl("http://127.0.0.1/feed.xml"));
        assertFalse(validator.isValidFeedUrl("http://192.168.1.20/feed.xml"));
        assertFalse(validator.isValidFeedUrl("http://[::1]/feed.xml"));
        assertFalse(validator.isValidFeedUrl("http://192.0.2.10/feed.xml"));
        assertFalse(validator.isValidFeedUrl("http://[2001:db8::1]/feed.xml"));
    }

    @Test
    void rejectsCustomPortsOversizedUrlsAndDocumentationRanges() {
        assertTrue(validator.isValidFeedUrl("https://example.org:443/feed.xml"));
        assertFalse(validator.isValidFeedUrl("http://example.org:80/feed.xml"));
        assertFalse(validator.isValidFeedUrl("https://example.org:8443/feed.xml"));
        assertFalse(validator.isValidFeedUrl("http://example.org:2379/feed.xml"));
        assertFalse(validator.isValidFeedUrl("https://example.org/" + "a".repeat(2_048)));
        assertFalse(validator.isValidFeedUrl("https://198.51.100.7/feed.xml"));
        assertFalse(validator.isValidFeedUrl("https://203.0.113.7/feed.xml"));
        assertFalse(validator.isValidFeedUrl("https://[64:ff9b::a9fe:a9fe]/feed.xml"));
        assertFalse(validator.isValidFeedUrl("https://[2002:0808:0808::1]/feed.xml"));
        assertTrue(validator.isValidFeedUrl("https://[2606:4700:4700::1111]/feed.xml"));
    }
}
