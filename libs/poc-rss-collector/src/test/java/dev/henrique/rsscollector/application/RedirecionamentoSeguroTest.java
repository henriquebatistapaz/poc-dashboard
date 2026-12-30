package dev.henrique.rsscollector.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RedirecionamentoSeguroTest {
    private final RssFeedLinkValidator validador = mock(RssFeedLinkValidator.class);

    private HttpURLConnection redireciona(String destino) throws IOException {
        var conexao = mock(HttpURLConnection.class);
        when(conexao.getResponseCode()).thenReturn(302);
        when(conexao.getHeaderField("Location")).thenReturn(destino);
        return conexao;
    }

    @Test
    void recusaRedirecionamentoParaEnderecoInterno() throws Exception {
        when(validador.resolvesOnlyToPublicAddresses(anyString())).thenReturn(true);
        var conexao = redireciona("https://localhost/x");
        var erro = assertThrows(IOException.class,
                () -> new BoundedFeedHttpFetcher(validador, u -> conexao).fetch("https://example.com/rss"));
        assertEquals("Feed redirected to an unsafe URL", erro.getMessage());
    }

    @Test
    void segueRedirecionamentoQueComecaEmHttp() throws Exception {
        when(validador.resolvesOnlyToPublicAddresses(anyString())).thenReturn(true);
        when(validador.isValidFeedUrl(anyString())).thenReturn(true);
        var primeira = redireciona("https://example.com/rss");
        var segunda = mock(HttpURLConnection.class);
        when(segunda.getResponseCode()).thenReturn(200);
        when(segunda.getInputStream()).thenReturn(new ByteArrayInputStream("<rss/>".getBytes()));
        assertEquals("<rss/>", new BoundedFeedHttpFetcher(validador,
                u -> "http".equals(u.getScheme()) ? primeira : segunda).fetch("http://example.com/rss"));
    }

    @Test
    void aceitaSomenteTiposDeFeed() {
        for (String tipo : List.of("application/rss+xml", "application/atom+xml", "application/xml", "text/xml",
                "application/xhtml+xml", "text/plain", "application/octet-stream")) {
            assertTrue(BoundedFeedHttpFetcher.isFeedContentType(tipo), tipo);
        }
        assertFalse(BoundedFeedHttpFetcher.isFeedContentType("text/html"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.0.0.1", "10.0.0.1", "127.0.0.1", "240.0.0.1", "[3fff::1]", "[2001:db8::1]"})
    void recusaIpNaoPublico(String host) {
        assertFalse(new RssFeedLinkValidator().isValidFeedUrl("https://" + host + "/rss"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"203.1.113.1", "[3ffe::1]", "[3fff:1000::1]", "[2606:4700::1]"})
    void aceitaIpPublico(String host) {
        assertTrue(new RssFeedLinkValidator().isValidFeedUrl("https://" + host + "/rss"));
    }
}
