package dev.henrique.collector.feed;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Queue;
import javax.net.ssl.HandshakeCompletedListener;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import org.junit.jupiter.api.Test;

/**
 * Socket/TLS em processo: exercita fetch(URI) inteiro (resolução pública,
 * retry entre endereços, SNI, handshake, requisição e leitura da resposta)
 * sem TCP real.
 */
class JdkHttpFeedFetcherCoberturaTest {

    static final class FakeSocket extends Socket {
        boolean closed;
        IOException connectError;
        SocketAddress connectedTo;
        int timeout;

        @Override public void connect(SocketAddress endpoint, int timeout) throws IOException {
            if (connectError != null) throw connectError;
            connectedTo = endpoint;
            this.timeout = timeout;
        }
        @Override public void setSoTimeout(int timeout) { this.timeout = timeout; }
        @Override public synchronized void close() { closed = true; }
    }

    static final class FakeTlsSocket extends SSLSocket {
        final ByteArrayOutputStream sent = new ByteArrayOutputStream();
        private final byte[] response;
        SSLParameters parameters = new SSLParameters();
        IOException handshakeError;
        boolean closed;

        FakeTlsSocket(String response) {
            this.response = response.getBytes(StandardCharsets.ISO_8859_1);
        }
        @Override public OutputStream getOutputStream() { return sent; }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(response); }
        @Override public void startHandshake() throws IOException {
            if (handshakeError != null) throw handshakeError;
        }
        @Override public SSLParameters getSSLParameters() { return parameters; }
        @Override public void setSSLParameters(SSLParameters parameters) { this.parameters = parameters; }
        @Override public synchronized void close() { closed = true; }
        @Override public String[] getSupportedCipherSuites() { return new String[0]; }
        @Override public String[] getEnabledCipherSuites() { return new String[0]; }
        @Override public void setEnabledCipherSuites(String[] suites) { }
        @Override public String[] getSupportedProtocols() { return new String[0]; }
        @Override public String[] getEnabledProtocols() { return new String[0]; }
        @Override public void setEnabledProtocols(String[] protocols) { }
        @Override public SSLSession getSession() { return null; }
        @Override public void addHandshakeCompletedListener(HandshakeCompletedListener listener) { }
        @Override public void removeHandshakeCompletedListener(HandshakeCompletedListener listener) { }
        @Override public void setUseClientMode(boolean mode) { }
        @Override public boolean getUseClientMode() { return true; }
        @Override public void setNeedClientAuth(boolean need) { }
        @Override public boolean getNeedClientAuth() { return false; }
        @Override public void setWantClientAuth(boolean want) { }
        @Override public boolean getWantClientAuth() { return false; }
        @Override public void setEnableSessionCreation(boolean flag) { }
        @Override public boolean getEnableSessionCreation() { return true; }
    }

    static final class FakeTlsFactory extends SSLSocketFactory {
        final Queue<Object> outcomes = new ArrayDeque<>();
        String lastHost;
        int lastPort;

        @Override public Socket createSocket(Socket socket, String host, int port, boolean autoClose)
                throws IOException {
            lastHost = host;
            lastPort = port;
            Object outcome = outcomes.remove();
            if (outcome instanceof IOException error) throw error;
            return (Socket) outcome;
        }
        @Override public String[] getDefaultCipherSuites() { return new String[0]; }
        @Override public String[] getSupportedCipherSuites() { return new String[0]; }
        @Override public Socket createSocket(String host, int port) { throw new UnsupportedOperationException(); }
        @Override public Socket createSocket(String host, int port, InetAddress localHost, int localPort) {
            throw new UnsupportedOperationException();
        }
        @Override public Socket createSocket(InetAddress host, int port) { throw new UnsupportedOperationException(); }
        @Override public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) {
            throw new UnsupportedOperationException();
        }
    }

    private static InetAddress publicAddress() {
        try {
            return InetAddress.getByAddress("example.com", new byte[]{8, 8, 8, 8});
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String okResponse(String body) {
        return "HTTP/1.1 200 OK\r\nContent-Length: " + body.length() + "\r\n\r\n" + body;
    }

    @Test
    void fetchSuccessWithHostnameSetsSniAndSendsRequest() throws Exception {
        FakeSocket socket = new FakeSocket();
        FakeTlsSocket tls = new FakeTlsSocket(okResponse("<rss/>"));
        FakeTlsFactory factory = new FakeTlsFactory();
        factory.outcomes.add(tls);
        var fetcher = new JdkHttpFeedFetcher(host -> new InetAddress[]{publicAddress()},
                () -> socket, () -> factory);
        byte[] body = fetcher.fetch(URI.create("https://example.com/feed?q=1"));
        assertArrayEquals("<rss/>".getBytes(StandardCharsets.UTF_8), body);
        assertEquals("example.com", factory.lastHost);
        assertEquals(443, factory.lastPort);
        assertEquals("HTTPS", tls.parameters.getEndpointIdentificationAlgorithm());
        assertEquals(1, tls.parameters.getServerNames().size());
        String request = tls.sent.toString(StandardCharsets.US_ASCII);
        assertTrue(request.startsWith("GET /feed?q=1 HTTP/1.1\r\nHost: example.com\r\n"));
        assertTrue(tls.closed);
        assertNotNull(socket.connectedTo);
    }

    @Test
    void fetchSuccessWithIpHostSkipsSniAndExplicit443() throws Exception {
        FakeTlsSocket tls = new FakeTlsSocket(okResponse("x"));
        FakeTlsFactory factory = new FakeTlsFactory();
        factory.outcomes.add(tls);
        var fetcher = new JdkHttpFeedFetcher(host -> new InetAddress[]{publicAddress()},
                FakeSocket::new, () -> factory);
        assertArrayEquals("x".getBytes(StandardCharsets.UTF_8),
                fetcher.fetch(URI.create("https://8.8.8.8:443/")));
        assertTrue(tls.parameters.getServerNames() == null || tls.parameters.getServerNames().isEmpty());
    }

    @Test
    void fetchRetriesNextAddressAndReportsLastFailure() throws Exception {
        InetAddress first = InetAddress.getByAddress("example.com", new byte[]{8, 8, 4, 4});
        InetAddress second = publicAddress();
        FakeSocket failing = new FakeSocket();
        failing.connectError = new IOException("connect refused");
        Queue<Socket> sockets = new ArrayDeque<>(java.util.List.of(failing, new FakeSocket()));
        FakeTlsFactory factory = new FakeTlsFactory();
        factory.outcomes.add(new FakeTlsSocket(okResponse("ok")));
        var fetcher = new JdkHttpFeedFetcher(host -> new InetAddress[]{first, second},
                sockets::remove, () -> factory);
        assertArrayEquals("ok".getBytes(StandardCharsets.UTF_8),
                fetcher.fetch(URI.create("https://example.com/feed")));

        FakeSocket failA = new FakeSocket();
        failA.connectError = new IOException("a");
        FakeSocket failB = new FakeSocket();
        failB.connectError = new IOException("b");
        Queue<Socket> failingSockets = new ArrayDeque<>(java.util.List.of(failA, failB));
        var failingFetcher = new JdkHttpFeedFetcher(host -> new InetAddress[]{first, second},
                failingSockets::remove, () -> factory);
        FeedFetchException error = assertThrows(FeedFetchException.class,
                () -> failingFetcher.fetch(URI.create("https://example.com/feed")));
        assertEquals("b", error.getCause().getMessage());
    }

    @Test
    void fetchWrapsResolutionFailureAndTlsCreationFailureClosesSocket() throws Exception {
        var unresolvable = new JdkHttpFeedFetcher(host -> { throw new UnknownHostException("no dns"); },
                FakeSocket::new, FakeTlsFactory::new);
        FeedFetchException error = assertThrows(FeedFetchException.class,
                () -> unresolvable.fetch(URI.create("https://example.com/feed")));
        assertTrue(error.getCause() instanceof UnknownHostException);

        FakeSocket socket = new FakeSocket();
        FakeTlsFactory factory = new FakeTlsFactory();
        factory.outcomes.add(new IOException("tls wrap failed"));
        var fetcher = new JdkHttpFeedFetcher(host -> new InetAddress[]{publicAddress()},
                () -> socket, () -> factory);
        assertThrows(FeedFetchException.class, () -> fetcher.fetch(URI.create("https://example.com/feed")));
        assertTrue(socket.closed);

        FakeTlsSocket tls = new FakeTlsSocket(okResponse("x"));
        tls.handshakeError = new IOException("handshake failed");
        FakeTlsFactory handshakeFactory = new FakeTlsFactory();
        handshakeFactory.outcomes.add(tls);
        var handshakeFetcher = new JdkHttpFeedFetcher(host -> new InetAddress[]{publicAddress()},
                FakeSocket::new, () -> handshakeFactory);
        assertThrows(FeedFetchException.class,
                () -> handshakeFetcher.fetch(URI.create("https://example.com/feed")));
        assertTrue(tls.closed);
    }

    @Test
    void defaultFactoryAndResponseLimits() throws Exception {
        assertNotNull(JdkHttpFeedFetcher.defaultSslFactory());
        assertTrue(JdkHttpFeedFetcher.buildRequest(URI.create("https://e.com"), 443)
                .startsWith("GET / HTTP/1.1"));

        // Cabeçalhos pequenos somando mais que o limite total.
        StringBuilder headers = new StringBuilder("HTTP/1.1 200 OK\r\n");
        for (int i = 0; i < 40; i++) headers.append("X-H").append(i).append(": ").append("a".repeat(500)).append("\r\n");
        headers.append("\r\n");
        assertThrows(FeedFetchException.class, () -> JdkHttpFeedFetcher.readResponseBody(
                new ByteArrayInputStream(headers.toString().getBytes(StandardCharsets.ISO_8859_1))));

        // Chunks demais.
        StringBuilder chunks = new StringBuilder("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n");
        chunks.append("1\r\na\r\n".repeat(10_001)).append("0\r\n\r\n");
        assertThrows(FeedFetchException.class, () -> JdkHttpFeedFetcher.readResponseBody(
                new ByteArrayInputStream(chunks.toString().getBytes(StandardCharsets.ISO_8859_1))));

        // Content-Type de feed aceito; HTML recusado.
        assertEquals(2, JdkHttpFeedFetcher.readResponseBody(new ByteArrayInputStream(
                "HTTP/1.1 200 OK\r\nContent-Type: application/rss+xml; charset=utf-8\r\nContent-Length: 2\r\n\r\nok"
                        .getBytes(StandardCharsets.ISO_8859_1))).length);
        assertThrows(FeedFetchException.class, () -> JdkHttpFeedFetcher.readResponseBody(
                new ByteArrayInputStream("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: 2\r\n\r\nok"
                        .getBytes(StandardCharsets.ISO_8859_1))));
        assertTrue(JdkHttpFeedFetcher.isFeedContentType("text/xml"));
        assertFalse(JdkHttpFeedFetcher.isFeedContentType("application/json"));

        // Trailers acima do limite.
        StringBuilder trailers = new StringBuilder(
                "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n1\r\na\r\n0\r\n");
        for (int i = 0; i < 40; i++) trailers.append("X-T").append(i).append(": ").append("a".repeat(500)).append("\r\n");
        trailers.append("\r\n");
        assertThrows(FeedFetchException.class, () -> JdkHttpFeedFetcher.readResponseBody(
                new ByteArrayInputStream(trailers.toString().getBytes(StandardCharsets.ISO_8859_1))));
    }

    @Test
    void parserResolverAndDateBranches() throws Exception {
        assertThrows(javax.xml.stream.XMLStreamException.class,
                () -> RssFeedParser.resolveExternal("p", "s", "b", "n"));
        var parser = new RssFeedParser();
        // Documento nulo: reader continua nulo no finally e o erro sobe.
        assertThrows(RuntimeException.class, () -> parser.parse(null,
                dev.henrique.collector.source.CollectorSource.WORDPRESS));
        // Item com título em branco e sem link é ignorado; data ausente vira null.
        String xml = "<rss><channel>"
                + "<item><title> </title></item>"
                + "<item><title>Ok</title><link>https://e.com/1</link></item>"
                + "</channel></rss>";
        var items = parser.parse(xml.getBytes(StandardCharsets.UTF_8),
                dev.henrique.collector.source.CollectorSource.WORDPRESS);
        assertEquals(1, items.size());
        assertEquals(null, items.getFirst().publishedAt());

        // DTD/entidade externa é rejeitado.
        String dtd = "<!DOCTYPE rss [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]>"
                + "<rss><channel><item><title>&xxe;</title><link>https://e.com/1</link></item></channel></rss>";
        assertThrows(FeedParseException.class, () -> parser.parse(dtd.getBytes(StandardCharsets.UTF_8),
                dev.henrique.collector.source.CollectorSource.WORDPRESS));
        String entity = "<!DOCTYPE rss [<!ENTITY nome \"valor\">]>"
                + "<rss><channel><item><title>&nome;</title><link>https://e.com/1</link></item></channel></rss>";
        assertThrows(FeedParseException.class, () -> parser.parse(entity.getBytes(StandardCharsets.UTF_8),
                dev.henrique.collector.source.CollectorSource.WORDPRESS));

        // Elemento aninhado dentro do item fecha sem encerrar o item.
        String noTitle = "<rss><channel><item><link>https://e.com/1</link></item></channel></rss>";
        assertEquals(0, parser.parse(noTitle.getBytes(StandardCharsets.UTF_8),
                dev.henrique.collector.source.CollectorSource.WORDPRESS).size());
        String nested = "<rss><channel><item><title>Ok</title><link>https://e.com/1</link>"
                + "<extra><sub>x</sub></extra></item></channel></rss>";
        assertEquals(1, parser.parse(nested.getBytes(StandardCharsets.UTF_8),
                dev.henrique.collector.source.CollectorSource.WORDPRESS).size());

        // parseDate nulo via reflexão.
        var parseDate = RssFeedParser.class.getDeclaredMethod("parseDate", String.class);
        parseDate.setAccessible(true);
        assertEquals(null, parseDate.invoke(null, new Object[]{null}));

        // buildRequest com path nulo.
        assertTrue(JdkHttpFeedFetcher.buildRequest(new URI(null, null, null, null), 443)
                .startsWith("GET / HTTP/1.1"));
    }
}
