package dev.henrique.collectorrunner.events;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.henrique.collectorrunner.domain.NormalizedSocialPost;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Outbox de eventos com mocks: nenhum Kafka real é acessado. */
class CollectedEventsTest {

    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    private final CollectedEventRepository outbox = mock(CollectedEventRepository.class);
    private final CollectedEvents events = new CollectedEvents(outbox, kafka, new JsonMapper(), "collector.items");

    @Test
    void recordGravaEnvelopeComTituloTruncadoEmMilCodePoints() {
        String textoLongo = "a".repeat(999) + "\uD83D\uDE00\uD83D\uDE00"; // 1001 code points
        events.record(new NormalizedSocialPost("alpha", "post-1", "autor", textoLongo,
                Instant.parse("2026-01-01T00:00:00Z"), "https://example.test/post-1"));

        var captor = ArgumentCaptor.forClass(CollectedEventOutbox.class);
        verify(outbox).save(captor.capture());
        CollectedEventOutbox saved = captor.getValue();
        assertEquals("5:alphapost-1", saved.eventKey());
        assertTrue(saved.envelope().contains("\"eventType\":\"item.collected\""));
        assertTrue(saved.envelope().contains("\"eventId\":\"" + saved.id() + "\""));
        assertTrue(saved.envelope().contains("\"correlationId\":\"5:alphapost-1\""));
        // Título cortado em 1000 code points sem quebrar o par surrogate do emoji.
        assertTrue(saved.envelope().contains("a".repeat(999) + "\uD83D\uDE00\""));
    }

    @Test
    void recordAceitaTextoNuloECurto() {
        events.record(new NormalizedSocialPost("beta", "post-2", "autor", null, null, "https://example.test/2"));
        events.record(new NormalizedSocialPost("beta", "post-3", "autor", "curto", null, "https://example.test/3"));

        var captor = ArgumentCaptor.forClass(CollectedEventOutbox.class);
        verify(outbox, org.mockito.Mockito.times(2)).save(captor.capture());
        assertTrue(captor.getAllValues().get(0).envelope().contains("\"title\":null"));
        assertTrue(captor.getAllValues().get(1).envelope().contains("\"title\":\"curto\""));
    }

    @Test
    void publishPendingEnviaERemoveCadaEventoConfirmado() throws Exception {
        var primeiro = new CollectedEventOutbox("id-1", "5:alphapost-1", "{\"n\":1}", Instant.now());
        var segundo = new CollectedEventOutbox("id-2", "4:betapost-2", "{\"n\":2}", Instant.now());
        when(outbox.findTop50ByOrderByCreatedAtAscIdAsc()).thenReturn(List.of(primeiro, segundo));
        when(kafka.send(eq("collector.items"), any(), any()))
                .thenReturn(CompletableFuture.completedFuture(null));

        events.publishPending();

        verify(kafka).send("collector.items", "5:alphapost-1", "{\"n\":1}");
        verify(kafka).send("collector.items", "4:betapost-2", "{\"n\":2}");
        verify(outbox).deleteById("id-1");
        verify(outbox).deleteById("id-2");
    }

    @Test
    void publishPendingSemEventosNaoEnviaNada() throws Exception {
        when(outbox.findTop50ByOrderByCreatedAtAscIdAsc()).thenReturn(List.of());

        events.publishPending();

        verify(kafka, never()).send(any(), any(), any());
        verify(outbox, never()).deleteById(any());
    }

    @Test
    void outboxProtegidoNasceVazioParaOJpa() {
        CollectedEventOutbox vazio = new CollectedEventOutbox();
        assertNull(vazio.id());
        assertNull(vazio.eventKey());
        assertNull(vazio.envelope());
    }
}
