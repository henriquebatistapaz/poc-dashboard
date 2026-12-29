package dev.henrique.collectorrunner.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.henrique.collectorrunner.domain.NormalizedSocialPost;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class SocialPostPersistenceServiceTest {
    @Autowired private SocialPostPersistenceService service;

    @Test
    void persistsNewPostsAndRejectsDuplicatesBySourceAndExternalId() {
        NormalizedSocialPost post = post("alpha", "post-1", "first");
        NormalizedSocialPost duplicate = post("alpha", "post-1", "updated payload");
        assertEquals(List.of(post), service.acceptNew(List.of(post)));
        assertEquals(List.of(), service.acceptNew(List.of(duplicate)));
        assertEquals(List.of(post), service.findAll());
    }

    @Test
    void identityIncludesSourceAndOrderIsNewestPublicationFirst() {
        NormalizedSocialPost older = post("alpha", "same-id", "older");
        NormalizedSocialPost newer = post("beta", "same-id", "newer");
        service.acceptNew(List.of(older, newer));
        assertEquals(List.of(newer, older), service.findAll());
    }

    @Test
    void validatesWholeBatchBeforeSavingAndRejectsInvalidIdentity() {
        NormalizedSocialPost good = post("alpha", "one", "good");
        NormalizedSocialPost missingId = post("alpha", " ", "invalid");
        assertThrows(IllegalArgumentException.class, () -> service.acceptNew(List.of(good, missingId)));
        assertEquals(List.of(), service.findAll());
        assertThrows(IllegalArgumentException.class, () -> service.acceptNew(null));
        assertThrows(IllegalArgumentException.class, () -> service.acceptNew(Collections.singletonList(null)));
    }

    @Test
    void enforcesDatabaseFieldLengths() {
        assertThrows(IllegalArgumentException.class, () -> service.acceptNew(List.of(post("x".repeat(101), "id", "bad"))));
        assertThrows(IllegalArgumentException.class, () -> service.acceptNew(List.of(post("alpha", "x".repeat(501), "bad"))));
    }

    @Test
    void rejectsOversizedFieldsUnsafePermalinkAndOversizedBatch() {
        assertThrows(IllegalArgumentException.class, () -> service.acceptNew(List.of(
                new NormalizedSocialPost("alpha", "1", "a".repeat(501), "t", null, "https://e.com/1"))));
        assertThrows(IllegalArgumentException.class, () -> service.acceptNew(List.of(
                new NormalizedSocialPost("alpha", "1", "a", "t".repeat(10_001), null, "https://e.com/1"))));
        assertThrows(IllegalArgumentException.class, () -> service.acceptNew(List.of(
                new NormalizedSocialPost("alpha", "1", "a", "t", null, "javascript:alert(1)"))));
        assertThrows(IllegalArgumentException.class, () -> service.acceptNew(List.of(
                new NormalizedSocialPost("alpha", "1", "a", "t", null, "https://user:pass@e.com/1"))));
        assertThrows(IllegalArgumentException.class, () -> service.acceptNew(List.of(
                new NormalizedSocialPost("alpha", "1", "a", "t", null, "https://e.com/" + "a".repeat(2_048)))));
        assertThrows(IllegalArgumentException.class, () -> service.acceptNew(List.of(
                new NormalizedSocialPost("alpha", "1", "a", "t", null, "https://e.com/\\u0000"))));
        assertThrows(IllegalArgumentException.class,
                () -> service.acceptNew(Collections.nCopies(1_001, post("alpha", "1", "t"))));
        // Permalink ausente/em branco e HTTP são aceitos.
        assertEquals(1, service.acceptNew(List.of(
                new NormalizedSocialPost("alpha", "ok-1", null, null, null, null))).size());
        assertEquals(1, service.acceptNew(List.of(
                new NormalizedSocialPost("alpha", "ok-2", "a", "t", null, "  "))).size());
        assertEquals(1, service.acceptNew(List.of(
                new NormalizedSocialPost("alpha", "ok-3", "a", "t", null, "http://e.com/3"))).size());
    }

    private NormalizedSocialPost post(String source, String id, String text) {
        Instant publishedAt = text.equals("older") ? Instant.parse("2026-01-01T00:00:00Z")
                : text.equals("newer") ? Instant.parse("2026-01-02T00:00:00Z")
                : Instant.parse("2026-01-01T00:00:00Z");
        return new NormalizedSocialPost(source, id, "author", text, publishedAt, "https://example.test/" + id);
    }
}
