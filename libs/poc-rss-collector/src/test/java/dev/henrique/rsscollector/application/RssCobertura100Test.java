package dev.henrique.rsscollector.application;

import dev.henrique.rsscollector.domain.FeedItem;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Cobertura 100% (programa 2026-12-25): ramos que faltavam, só mocks/fixtures. */
class RssCobertura100Test {

    private static final String VALID_RSS =
            "<rss version='2.0'><channel><title>T</title>"
                    + "<item><title>1</title><link>https://example.com/1</link></item></channel></rss>";

    @Test
    void validatorDnsMockadoEEnderecosMockados() throws Exception {
        RssFeedLinkValidator val = new RssFeedLinkValidator();
        InetAddress publicAddress = InetAddress.getByAddress("example.com", new byte[] {93, (byte) 184, (byte) 216, 34});
        InetAddress privateAddress = InetAddress.getByAddress("example.com", new byte[] {10, 0, 0, 1});

        // DNS vazio, DNS com endereço privado no meio e DNS falhando: tudo falso, sem rede real
        try (MockedStatic<InetAddress> dns = mockStatic(InetAddress.class)) {
            dns.when(() -> InetAddress.getAllByName("example.com")).thenReturn(new InetAddress[0]);
            assertFalse(val.resolvesOnlyToPublicAddresses("https://example.com/rss"));
        }
        try (MockedStatic<InetAddress> dns = mockStatic(InetAddress.class)) {
            dns.when(() -> InetAddress.getAllByName("example.com"))
                    .thenReturn(new InetAddress[] {publicAddress, privateAddress});
            assertFalse(val.resolvesOnlyToPublicAddresses("https://example.com/rss"));
        }
        try (MockedStatic<InetAddress> dns = mockStatic(InetAddress.class)) {
            dns.when(() -> InetAddress.getAllByName("example.com")).thenThrow(new UnknownHostException("dns"));
            assertFalse(val.resolvesOnlyToPublicAddresses("https://example.com/rss"));
        }
        // Falha ao resolver literal IP dentro de isPublicHost
        try (MockedStatic<InetAddress> dns = mockStatic(InetAddress.class)) {
            dns.when(() -> InetAddress.getByName("8.8.8.8")).thenThrow(new UnknownHostException("dns"));
            assertFalse(val.isValidFeedUrl("https://8.8.8.8/rss"));
        }

        // isPublicAddress com endereços mockados: faixas que os predicados do JDK
        // interceptariam antes (loopback, multicast, link-local, site-local)
        Method isPub = RssFeedLinkValidator.class.getDeclaredMethod("isPublicAddress", InetAddress.class);
        isPub.setAccessible(true);
        Object[][] ipv4 = {
                {new byte[] {0, 1, 1, 1}, false}, {new byte[] {10, 0, 0, 1}, false},
                {new byte[] {127, 0, 0, 1}, false}, {new byte[] {(byte) 224, 0, 0, 1}, false},
                {new byte[] {100, 64, 0, 1}, false}, {new byte[] {100, 63, 0, 1}, true},
                {new byte[] {100, (byte) 128, 0, 1}, true},
                {new byte[] {(byte) 169, (byte) 254, 1, 1}, false}, {new byte[] {(byte) 169, (byte) 253, 1, 1}, true},
                {new byte[] {(byte) 172, 16, 0, 1}, false}, {new byte[] {(byte) 172, 31, 0, 1}, false},
                {new byte[] {(byte) 172, 15, 0, 1}, true}, {new byte[] {(byte) 172, 32, 0, 1}, true},
                {new byte[] {(byte) 192, 0, 0, 1}, false}, {new byte[] {(byte) 192, 1, 1, 1}, true},
                {new byte[] {(byte) 192, (byte) 168, 1, 1}, false},
                {new byte[] {(byte) 192, 88, 99, 1}, false}, {new byte[] {(byte) 192, 88, 98, 1}, true},
                {new byte[] {(byte) 198, 18, 0, 1}, false}, {new byte[] {(byte) 198, 19, 0, 1}, false},
                {new byte[] {(byte) 198, 20, 0, 1}, true}, {new byte[] {8, 8, 8, 8}, true},
                {new byte[] {(byte) 198, 51, 100, 1}, false}, {new byte[] {(byte) 198, 51, 99, 1}, true},
                {new byte[] {(byte) 203, 0, 113, 1}, false}, {new byte[] {(byte) 203, 0, 112, 1}, true},
        };
        for (Object[] caso : ipv4) {
            InetAddress address = mock(InetAddress.class);
            when(address.getAddress()).thenReturn((byte[]) caso[0]);
            assertEquals(caso[1], isPub.invoke(val, address));
        }
        Object[][] ipv6 = {
                {new byte[] {(byte) 0xfc, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1}, false},
                {new byte[] {(byte) 0xfd, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1}, false},
                {new byte[] {0x20, 0x01, 0x0d, (byte) 0xb8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1}, false},
                {new byte[] {0x20, 0x01, 0x0d, (byte) 0xb9, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1}, true},
                {new byte[] {0x20, 0x01, 0x0c, (byte) 0xb8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1}, true},
                {new byte[] {0x20, 0x02, 0x0d, (byte) 0xb8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1}, false},
                {new byte[] {0x20, 0x01, 0x00, 0x00, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1}, false},
                {new byte[] {0x20, 0x01, 0x02, 0x00, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1}, true},
                {new byte[] {0x3f, (byte) 0xff, 0x00, 0x00, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1}, false},
                {new byte[] {0x3f, (byte) 0xff, 0x10, 0x00, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1}, true},
                {new byte[] {0x00, 0x64, (byte) 0xff, (byte) 0x9b, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1}, false},
                {new byte[] {(byte) 0xfe, (byte) 0x80, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1}, false},
                {new byte[] {(byte) 0xfe, (byte) 0xbf, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1}, false},
                {new byte[] {(byte) 0xfe, 0x00, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1}, false},
                {new byte[] {(byte) 0xff, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1}, false},
                {new byte[] {0x26, 0x06, 0x47, 0x00, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1}, true},
        };
        for (Object[] caso : ipv6) {
            InetAddress address = mock(InetAddress.class);
            when(address.getAddress()).thenReturn((byte[]) caso[0]);
            assertEquals(caso[1], isPub.invoke(val, address));
        }
    }

    @Test
    void fetcherPadraoParserAtomInvalidoENormalizerIpv6() throws Exception {
        // Factory padrão só cria a conexão (openConnection não conecta): sem rede
        BoundedFeedHttpFetcher fetcher = new BoundedFeedHttpFetcher(new RssFeedLinkValidator());
        Field field = BoundedFeedHttpFetcher.class.getDeclaredField("connectionFactory");
        field.setAccessible(true);
        BoundedFeedHttpFetcher.HttpConnectionFactory factory =
                (BoundedFeedHttpFetcher.HttpConnectionFactory) field.get(fetcher);
        HttpURLConnection connection = factory.open(URI.create("https://example.com/rss"));
        assertNotNull(connection);
        connection.disconnect();

        RssFeedParser parser = new RssFeedParser(new RssFeedLinkValidator());
        String atomHrefInvalido = """
                <feed xmlns="http://www.w3.org/2005/Atom">
                  <id>1</id><title>T</title><updated>2024-01-01T00:00:00Z</updated>
                  <entry><title>E</title><link href="ht tp://bad uri"/></entry>
                </feed>
                """;
        assertTrue(parser.parse("https://example.com/atom.xml", atomHrefInvalido).isEmpty());
        String atomValido = """
                <feed xmlns="http://www.w3.org/2005/Atom">
                  <id>1</id><title>T</title><updated>2024-01-01T00:00:00Z</updated>
                  <entry><title>E</title><link href="https://example.com/e"/></entry>
                </feed>
                """;
        // URL do feed com espaços nas pontas valida (trim), mas resolve do Atom falha sem derrubar
        assertTrue(parser.parse(" https://example.com/atom.xml ", atomValido).isEmpty());
        assertEquals(1, parser.parse("https://example.com/atom.xml", atomValido).size());

        RssFeedLinkNormalizer norm = new RssFeedLinkNormalizer();
        assertEquals("https://[2606:4700::1]:8443/a",
                norm.normalize(URI.create("https://[2606:4700::1]:8443/a")).toString());
    }

    @Test
    void registryEventosIpv6CorridasEEventKey() throws Exception {
        RssFeedLinkValidator linkVal = new RssFeedLinkValidator();
        RssFeedParser parser = new RssFeedParser(linkVal);
        RssFeedValidator validator = new RssFeedValidator(linkVal, parser);
        FeedDocumentFetcher fetcher = mock(FeedDocumentFetcher.class);
        when(fetcher.fetch(anyString())).thenReturn(VALID_RSS);

        // Outbox presente: record no register e no refresh
        RssEventOutbox events = mock(RssEventOutbox.class);
        FeedRegistryService comEventos =
                new FeedRegistryService(linkVal, fetcher, validator, parser, Optional.of(events));
        var summary = comEventos.register("https://[2606:4700::1]/feed.xml");
        assertEquals("https://[2606:4700::1]/feed.xml", summary.feedUrl().toString());
        assertEquals(1, summary.itemCount());
        comEventos.refresh(summary.id());
        verify(events, times(2)).record(anyList(), any(Instant.class));
        // Sem path e com query na normalização da URL do feed
        assertEquals("https://example.com?x=1", comEventos.register("https://example.com?x=1").feedUrl().toString());

        // Corrida: o mesmo feed é registrado durante o fetch -> segundo check devolve o existente
        AtomicReference<FeedRegistryService> ref = new AtomicReference<>();
        AtomicBoolean primeira = new AtomicBoolean(true);
        FeedDocumentFetcher fetcherCorrida = mock(FeedDocumentFetcher.class);
        when(fetcherCorrida.fetch(anyString())).thenAnswer(invocation -> {
            if (primeira.compareAndSet(true, false)) {
                ref.get().register("https://example.com/corrida.xml");
            }
            return VALID_RSS;
        });
        FeedRegistryService corrida = new FeedRegistryService(linkVal, fetcherCorrida, validator, parser);
        ref.set(corrida);
        var corridaSummary = corrida.register("https://example.com/corrida.xml");
        assertEquals(1, corrida.listFeeds().size());
        assertEquals(corridaSummary.id(), corrida.listFeeds().get(0).id());

        // Corrida: registro enche durante o fetch -> segundo check de lotação lança
        AtomicReference<FeedRegistryService> refCheio = new AtomicReference<>();
        AtomicBoolean primeiraCheio = new AtomicBoolean(true);
        FeedDocumentFetcher fetcherCheio = mock(FeedDocumentFetcher.class);
        when(fetcherCheio.fetch(anyString())).thenAnswer(invocation -> {
            String url = invocation.getArgument(0);
            if (url.endsWith("/alvo.xml") && primeiraCheio.compareAndSet(true, false)) {
                for (int i = 0; i < 100; i++) {
                    refCheio.get().register("https://example.com/feed" + i + ".xml");
                }
            }
            return VALID_RSS;
        });
        FeedRegistryService cheio = new FeedRegistryService(linkVal, fetcherCheio, validator, parser);
        refCheio.set(cheio);
        assertThrows(IllegalStateException.class, () -> cheio.register("https://example.com/alvo.xml"));
        assertEquals(100, cheio.listFeeds().size());

        // eventKey sem SHA-256 (mockStatic): erro claro
        FeedItem item = new FeedItem("https://example.com/feed", "1", "T",
                URI.create("https://example.com/1"), Instant.EPOCH);
        assertEquals(64, FeedRegistryService.eventKey(item).length());
        try (MockedStatic<MessageDigest> digest = mockStatic(MessageDigest.class)) {
            digest.when(() -> MessageDigest.getInstance("SHA-256"))
                    .thenThrow(new NoSuchAlgorithmException("sem sha"));
            assertThrows(IllegalStateException.class, () -> FeedRegistryService.eventKey(item));
        }
    }

    @Test
    void outboxLocalizacaoEFalhasDeRecord(@TempDir Path folder) throws Exception {
        @SuppressWarnings("unchecked")
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        JsonMapper json = new JsonMapper();
        String db = folder.resolve("events.db").toString();

        assertThrows(IllegalArgumentException.class,
                () -> new RssEventOutbox(kafka, json, db, "collector.items", "x".repeat(257)));

        // Localização em branco: envelope sem location
        RssEventOutbox outbox = new RssEventOutbox(kafka, json, db, "collector.items", "  ");
        FeedItem item = new FeedItem("https://example.com/feed", "1", "T",
                URI.create("https://example.com/1"), Instant.EPOCH);
        outbox.record(List.of(item), Instant.EPOCH);
        when(kafka.send(eq("collector.items"), anyString(), anyString()))
                .thenReturn(CompletableFuture.completedFuture(null));
        outbox.publishPending();
        var envelope = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(kafka).send(eq("collector.items"), anyString(), envelope.capture());
        assertFalse(envelope.getValue().contains("location"));

        // Falha no batch + falha no rollback (suprimida) -> IOException com causa e suprimida
        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        SQLException batchFailure = new SQLException("batch");
        when(statement.executeBatch()).thenThrow(batchFailure);
        doThrow(new SQLException("rollback")).when(connection).rollback();
        try (MockedStatic<DriverManager> driver = mockStatic(DriverManager.class)) {
            driver.when(() -> DriverManager.getConnection(anyString())).thenReturn(connection);
            IOException failure = assertThrows(IOException.class,
                    () -> outbox.record(List.of(item), Instant.EPOCH));
            assertSame(batchFailure, failure.getCause());
            assertEquals(1, failure.getCause().getSuppressed().length);
        }

        // Falha de runtime no batch + rollback ok -> runtime propaga
        Connection connection2 = mock(Connection.class);
        PreparedStatement statement2 = mock(PreparedStatement.class);
        when(connection2.prepareStatement(anyString())).thenReturn(statement2);
        when(statement2.executeBatch()).thenThrow(new IllegalStateException("runtime"));
        try (MockedStatic<DriverManager> driver = mockStatic(DriverManager.class)) {
            driver.when(() -> DriverManager.getConnection(anyString())).thenReturn(connection2);
            assertThrows(IllegalStateException.class, () -> outbox.record(List.of(item), Instant.EPOCH));
            verify(connection2).rollback();
        }
    }
}
