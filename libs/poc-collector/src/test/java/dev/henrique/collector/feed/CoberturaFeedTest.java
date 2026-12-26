package dev.henrique.collector.feed;

import static org.junit.jupiter.api.Assertions.*;

import dev.henrique.collector.source.CollectorSource;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;
import org.junit.jupiter.api.Test;

/** Cobertura 100% do parser RSS/Atom e do fetcher TLS (socket falso em memória, sem TCP). */
class CoberturaFeedTest {
    private final RssFeedParser parser = new RssFeedParser();

    private List<FeedItem> parse(String xml) {
        return parser.parse(xml.getBytes(StandardCharsets.UTF_8), CollectorSource.WORDPRESS);
    }

    @Test
    void parserBranches() {
        // RSS completo, datas em formatos variados, itens incompletos ignorados
        var items = parse("""
                <rss><channel>
                <item><title> A </title><guid> g1 </guid><link>https://e.org/1</link>
                <pubDate>2026-11-05T10:00:00Z</pubDate><description>ignora</description></item>
                <item><title>B</title><link>http://e.org/2</link>
                <pubDate>2026-11-05T10:00:00+03:00</pubDate></item>
                <item><title>C</title><link>https://e.org/3</link>
                <pubDate>Thu, 05 Nov 2026 10:00:00 GMT</pubDate></item>
                <item><title>D</title><link>https://e.org/4</link><pubDate>ontem</pubDate></item>
                <item><title>E</title><link>https://e.org/5</link><pubDate> </pubDate></item>
                <item><title> </title><link>https://e.org/6</link></item>
                <item><link>https://e.org/7</link></item>
                <item><title>Sem link</title></item>
                </channel></rss>""");
        assertEquals(5, items.size());
        assertEquals("g1", items.get(0).sourceId());
        assertEquals("http://e.org/2", items.get(1).sourceId());
        assertNotNull(items.get(1).publishedAt());
        assertNotNull(items.get(2).publishedAt());
        assertNull(items.get(3).publishedAt());
        assertNull(items.get(4).publishedAt());
        // Atom: link alternate/self/sem rel, id, published/updated
        var atom = parse("""
                <feed xmlns="http://www.w3.org/2005/Atom">
                <entry><id>a1</id><title>A</title><link rel="self" href="https://e.org/self"/>
                <link rel="alternate" href="https://e.org/a"/><updated>2026-11-05T10:00:00Z</updated></entry>
                <entry><title>B</title><link href="https://e.org/b"/>
                <published>2026-11-05T10:00:00Z</published></entry>
                </feed>""");
        assertEquals(2, atom.size());
        assertEquals("https://e.org/a", atom.get(0).link().toString());
        assertEquals("https://e.org/b", atom.get(1).link().toString());
        // RDF
        assertEquals(1, parse("""
                <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
                <item><title>T</title><link>https://e.org/1</link></item></rdf:RDF>""").size());
        // raiz não reconhecida, XML inválido, DTD, link rejeitado
        assertThrows(FeedParseException.class, () -> parse("<html><body>x</body></html>"));
        assertThrows(FeedParseException.class, () -> parse("<rss><channel>"));
        assertThrows(FeedParseException.class, () -> parse(
                "<?xml version=\"1.0\"?><!DOCTYPE rss [<!ENTITY x \"y\">]><rss></rss>"));
        assertThrows(FeedParseException.class, () -> parse(
                "<rss><channel><item><title>T</title><link>ftp://e.org/1</link></item></channel></rss>"));
        assertThrows(FeedParseException.class, () -> parse(
                "<rss><channel><item><title>T</title><link>/relativo</link></item></channel></rss>"));
        assertThrows(FeedParseException.class, () -> parse(
                "<rss><channel><item><title>T</title><link>https://user@e.org/1</link></item></channel></rss>"));
        assertThrows(FeedParseException.class, () -> parse(
                "<rss><channel><item><title>T</title><link>https:///sem-host</link></item></channel></rss>"));
        // limite de itens
        StringBuilder muitos = new StringBuilder("<rss><channel>");
        for (int i = 0; i <= RssFeedParser.MAX_ITEMS; i++) {
            muitos.append("<item><title>T").append(i).append("</title><link>https://e.org/")
                    .append(i).append("</link></item>");
        }
        muitos.append("</channel></rss>");
        assertThrows(FeedParseException.class, () -> parse(muitos.toString()));
        // guid em branco usa link como id; entidade externa rejeitada; documento nulo
        assertEquals("https://e.org/9", parse(
                "<rss><channel><item><title>T</title><guid> </guid><link>https://e.org/9</link></item></channel></rss>")
                .getFirst().sourceId());
        assertThrows(FeedParseException.class, () -> parse(
                "<?xml version=\"1.0\"?><!DOCTYPE rss [<!ENTITY x SYSTEM \"file:///etc/passwd\">]>"
                        + "<rss><channel><item><title>&x;</title><link>https://e.org/1</link></item></channel></rss>"));
        assertThrows(NullPointerException.class, () -> parser.parse(null, CollectorSource.WORDPRESS));
        assertThrows(FeedParseException.class, () -> parse(
                "<?xml version=\"1.0\"?><!DOCTYPE rss [<!ENTITY % x SYSTEM \"file:///etc/passwd\"> %x;]>"
                        + "<rss><channel></channel></rss>"));
        // entidade pré-definida e referência de entidade
        assertEquals(1, parse("<rss><channel><item><title>A &amp; B</title>"
                + "<link>https://e.org/1</link></item></channel></rss>").size());
        // elementos fora de item e item aninhado
        assertEquals(1, parse("<rss><channel><title>canal</title>"
                + "<item><title>T</title><link>https://e.org/1</link></item></channel></rss>").size());
        // exceções simples
        assertEquals("x", new FeedParseException("x").getMessage());
        assertEquals("x", new FeedFetchException("x").getMessage());
        assertEquals("x", new FeedFetchException("x", new IOException("y")).getMessage());
    }

    /** SSLSocket falso: streams em memória. */
    static final class FakeTls extends SSLSocket {
        private final InputStream in;
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private SSLParameters parameters = new SSLParameters();
        boolean handshake;
        boolean closeThrows;
        FakeTls(String resposta) {
            this.in = new ByteArrayInputStream(resposta.getBytes(StandardCharsets.ISO_8859_1)) {
                @Override public void close() throws IOException {
                    if (closeThrows) throw new IOException("close falhou");
                    super.close();
                }
            };
        }
        @Override public void close() throws IOException {
            if (closeThrows) throw new IOException("close tls falhou");
            super.close();
        }
        String request() { return out.toString(StandardCharsets.US_ASCII); }
        @Override public InputStream getInputStream() { return in; }
        @Override public OutputStream getOutputStream() { return out; }
        @Override public SSLParameters getSSLParameters() { return parameters; }
        @Override public void setSSLParameters(SSLParameters p) { this.parameters = p; }
        @Override public void startHandshake() { handshake = true; }
        @Override public String[] getSupportedCipherSuites() { return new String[0]; }
        @Override public String[] getEnabledCipherSuites() { return new String[0]; }
        @Override public void setEnabledCipherSuites(String[] suites) { }
        @Override public String[] getSupportedProtocols() { return new String[0]; }
        @Override public String[] getEnabledProtocols() { return new String[0]; }
        @Override public void setEnabledProtocols(String[] protocols) { }
        @Override public SSLSession getSession() { return null; }
        @Override public void addHandshakeCompletedListener(javax.net.ssl.HandshakeCompletedListener l) { }
        @Override public void removeHandshakeCompletedListener(javax.net.ssl.HandshakeCompletedListener l) { }
        @Override public void setUseClientMode(boolean mode) { }
        @Override public boolean getUseClientMode() { return true; }
        @Override public void setNeedClientAuth(boolean need) { }
        @Override public boolean getNeedClientAuth() { return false; }
        @Override public void setWantClientAuth(boolean want) { }
        @Override public boolean getWantClientAuth() { return false; }
        @Override public void setEnableSessionCreation(boolean flag) { }
        @Override public boolean getEnableSessionCreation() { return true; }
    }

    private JdkHttpFeedFetcher fetcher(String resposta, FakeTls[] captura) {
        return new JdkHttpFeedFetcher(
                host -> new InetAddress[]{InetAddress.getByName("8.8.8.8")},
                (address, host, port) -> {
                    var tls = new FakeTls(resposta);
                    captura[0] = tls;
                    return tls;
                });
    }

    private byte[] fetch(String resposta, String url) {
        return fetcher(resposta, new FakeTls[1]).fetch(URI.create(url));
    }

    @Test
    void fetcherSuccessVariants() {
        var captura = new FakeTls[1];
        byte[] body = fetcher("HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\nhello", captura)
                .fetch(URI.create("https://example.org/feed?x=1"));
        assertEquals("hello", new String(body, StandardCharsets.UTF_8));
        assertTrue(captura[0].handshake);
        assertTrue(captura[0].request().startsWith("GET /feed?x=1 HTTP/1.1\r\nHost: example.org\r\n"));
        assertEquals("HTTPS", captura[0].getSSLParameters().getEndpointIdentificationAlgorithm());
        assertEquals(1, captura[0].getSSLParameters().getServerNames().size());
        // raiz sem path, porta explícita 443, host IP (sem SNI)
        assertEquals("hi", new String(fetch("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nhi",
                "https://8.8.8.8:443"), StandardCharsets.UTF_8));
        var capturaIp = new FakeTls[1];
        fetcher("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nhi", capturaIp)
                .fetch(URI.create("https://8.8.8.8/feed"));
        assertTrue(capturaIp[0].request().startsWith("GET /feed HTTP/1.1"));
        assertTrue(capturaIp[0].getSSLParameters().getServerNames() == null
                || capturaIp[0].getSSLParameters().getServerNames().isEmpty());
        // host IPv6 (sem SNI) e status 1xx
        assertEquals("ok", new String(fetch("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok",
                "https://[2606:4700:4700::1111]/feed"), StandardCharsets.UTF_8));
        assertThrows(FeedFetchException.class, () -> fetch(
                "HTTP/1.1 199 Early\r\nContent-Length: 0\r\n\r\n", "https://example.org/feed"));
        // chunked com extensão e trailer, identity, sem content-length (EOF)
        assertEquals("hello world", new String(fetch(
                "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nContent-Encoding: identity\r\n\r\n"
                        + "5;ext=1\r\nhello\r\n6\r\n world\r\n0\r\nX-Trailer: 1\r\n\r\n",
                "https://example.org/feed"), StandardCharsets.UTF_8));
        assertEquals("abc", new String(fetch("HTTP/1.1 200 OK\r\nX-A: 1\r\n\r\nabc",
                "https://example.org/feed"), StandardCharsets.UTF_8));
        // header repetido não-ambíguo
        assertEquals("ok", new String(fetch(
                "HTTP/1.1 200 OK\r\nSet-Cookie: a\r\nSet-Cookie: b\r\nContent-Length: 2\r\n\r\nok",
                "https://example.org/feed"), StandardCharsets.UTF_8));
    }

    @Test
    void connectTlsSeamAndDefaultResolver() throws Exception {
        // resolver padrão: loopback é rejeitado antes de qualquer socket
        assertThrows(FeedFetchException.class,
                () -> new JdkHttpFeedFetcher().fetch(URI.create("https://127.0.0.1/feed")));
        var plain = new java.net.Socket() {
            boolean connected;
            boolean closed;
            @Override public void connect(java.net.SocketAddress endpoint, int timeout) { connected = true; }
            @Override public synchronized void setSoTimeout(int timeout) { }
            @Override public synchronized void close() { closed = true; }
        };
        var factory = new javax.net.ssl.SSLSocketFactory() {
            @Override public String[] getDefaultCipherSuites() { return new String[0]; }
            @Override public String[] getSupportedCipherSuites() { return new String[0]; }
            @Override public java.net.Socket createSocket(java.net.Socket s, String host, int port,
                                                          boolean autoClose) {
                return new FakeTls("");
            }
            @Override public java.net.Socket createSocket(String host, int port) { return null; }
            @Override public java.net.Socket createSocket(String host, int port,
                                                          InetAddress local, int localPort) { return null; }
            @Override public java.net.Socket createSocket(InetAddress host, int port) { return null; }
            @Override public java.net.Socket createSocket(InetAddress address, int port,
                                                          InetAddress local, int localPort) { return null; }
        };
        var tls = JdkHttpFeedFetcher.connectTls(InetAddress.getByName("8.8.8.8"), "example.org", 443,
                () -> plain, factory);
        assertNotNull(tls);
        assertTrue(plain.connected);
        assertFalse(plain.closed);
        var factoryQuebrada = new javax.net.ssl.SSLSocketFactory() {
            @Override public String[] getDefaultCipherSuites() { return new String[0]; }
            @Override public String[] getSupportedCipherSuites() { return new String[0]; }
            @Override public java.net.Socket createSocket(java.net.Socket s, String host, int port,
                                                          boolean autoClose) throws IOException {
                throw new IOException("sem TLS");
            }
            @Override public java.net.Socket createSocket(String host, int port) { return null; }
            @Override public java.net.Socket createSocket(String host, int port,
                                                          InetAddress local, int localPort) { return null; }
            @Override public java.net.Socket createSocket(InetAddress host, int port) { return null; }
            @Override public java.net.Socket createSocket(InetAddress address, int port,
                                                          InetAddress local, int localPort) { return null; }
        };
        assertThrows(IOException.class, () -> JdkHttpFeedFetcher.connectTls(
                InetAddress.getByName("8.8.8.8"), "example.org", 443, () -> plain, factoryQuebrada));
        assertTrue(plain.closed);
        // delegate padrão: conecta num ServerSocket local (bind+backlog, sem cliente HTTP)
        try (var server = new java.net.ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
             var tlsReal = JdkHttpFeedFetcher.connectTls(
                     InetAddress.getByName("127.0.0.1"), "localhost", server.getLocalPort())) {
            assertNotNull(tlsReal);
        }
    }

    @Test
    void fetcherValidationAndErrors() {
        var padrao = new JdkHttpFeedFetcher();
        assertThrows(FeedFetchException.class, () -> padrao.fetch(URI.create("http://example.org/feed")));
        assertThrows(FeedFetchException.class, () -> padrao.fetch(URI.create("https:///sem-host")));
        assertThrows(FeedFetchException.class, () -> padrao.fetch(URI.create("https://example.org:8443/feed")));
        var semDns = new JdkHttpFeedFetcher(host -> { throw new java.net.UnknownHostException("nx"); });
        assertThrows(FeedFetchException.class, () -> semDns.fetch(URI.create("https://example.org/feed")));
        var privado = new JdkHttpFeedFetcher(
                host -> new InetAddress[]{InetAddress.getByName("127.0.0.1")});
        assertThrows(FeedFetchException.class, () -> privado.fetch(URI.create("https://example.org/feed")));
        // conexão falha em todos os endereços; segundo endereço funciona
        var dois = new JdkHttpFeedFetcher(
                host -> new InetAddress[]{InetAddress.getByName("8.8.8.8"), InetAddress.getByName("8.8.4.4")},
                (address, host, port) -> {
                    if (address.getHostAddress().equals("8.8.8.8")) throw new IOException("recusou");
                    return new FakeTls("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok");
                });
        assertEquals("ok", new String(dois.fetch(URI.create("https://example.org/feed")), StandardCharsets.UTF_8));
        var todosFalham = new JdkHttpFeedFetcher(
                host -> new InetAddress[]{InetAddress.getByName("8.8.8.8")},
                (address, host, port) -> { throw new IOException("recusou"); });
        assertThrows(FeedFetchException.class, () -> todosFalham.fetch(URI.create("https://example.org/feed")));
        // status e encodings
        assertThrows(FeedFetchException.class, () -> fetch(
                "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n", "https://example.org/feed"));
        assertThrows(FeedFetchException.class, () -> fetch(
                "HTTP/1.1 200 OK\r\nContent-Encoding: gzip\r\nContent-Length: 0\r\n\r\n", "https://example.org/feed"));
        assertThrows(FeedFetchException.class, () -> fetch(
                "HTTP/1.1 200 OK\r\nTransfer-Encoding: gzip\r\n\r\n", "https://example.org/feed"));
        // headers inválidos
        assertThrows(FeedFetchException.class, () -> fetch("OI\r\n\r\n", "https://example.org/feed"));
        assertThrows(FeedFetchException.class, () -> fetch("HTTP/2 200\r\n\r\n", "https://example.org/feed"));
        assertThrows(FeedFetchException.class, () -> fetch("HTTP/1.1 abc\r\n\r\n", "https://example.org/feed"));
        assertThrows(FeedFetchException.class, () -> fetch(
                "HTTP/1.1 200 OK\r\n dobrado\r\n\r\n", "https://example.org/feed"));
        assertThrows(FeedFetchException.class, () -> fetch(
                "HTTP/1.1 200 OK\r\n\tdobrado\r\n\r\n", "https://example.org/feed"));
        assertThrows(FeedFetchException.class, () -> fetch(
                "HTTP/1.1 200 OK\r\nsem-dois-pontos\r\n\r\n", "https://example.org/feed"));
        assertThrows(FeedFetchException.class, () -> fetch(
                "HTTP/1.1 200 OK\r\n: vazio\r\n\r\n", "https://example.org/feed"));
        assertThrows(FeedFetchException.class, () -> fetch(
                "HTTP/1.1 200 OK\r\nContent-Length: 1\r\nContent-Length: 1\r\n\r\nx", "https://example.org/feed"));
        assertThrows(FeedFetchException.class, () -> fetch(
                "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nTransfer-Encoding: chunked\r\n\r\n",
                "https://example.org/feed"));
        assertThrows(FeedFetchException.class, () -> fetch(
                "HTTP/1.1 200 OK\r\nContent-Encoding: identity\r\nContent-Encoding: identity\r\n\r\n",
                "https://example.org/feed"));
        // headers gigantes
        StringBuilder headers = new StringBuilder("HTTP/1.1 200 OK\r\n");
        for (int i = 0; i < 40; i++) headers.append("X-H").append(i).append(": ").append("v".repeat(500)).append("\r\n");
        headers.append("\r\n");
        assertThrows(FeedFetchException.class, () -> fetch(headers.toString(), "https://example.org/feed"));
        // linha gigante e EOF inesperado
        assertThrows(FeedFetchException.class, () -> fetch(
                "HTTP/1.1 200 OK\r\nX: " + "v".repeat(9000) + "\r\n\r\n", "https://example.org/feed"));
        assertThrows(FeedFetchException.class, () -> fetch("HTTP/1.1 200 OK\r\nX: 1", "https://example.org/feed"));
        // content-length inválido/grande/curto/negativo
        assertThrows(FeedFetchException.class, () -> fetch(
                "HTTP/1.1 200 OK\r\nContent-Length: abc\r\n\r\n", "https://example.org/feed"));
        assertThrows(FeedFetchException.class, () -> fetch(
                "HTTP/1.1 200 OK\r\nContent-Length: -1\r\n\r\n", "https://example.org/feed"));
        assertThrows(FeedFetchException.class, () -> fetch(
                "HTTP/1.1 200 OK\r\nContent-Length: 1000001\r\n\r\n", "https://example.org/feed"));
        assertThrows(FeedFetchException.class, () -> fetch(
                "HTTP/1.1 200 OK\r\nContent-Length: 10\r\n\r\ncurto", "https://example.org/feed"));
        // EOF maior que limite
        assertThrows(FeedFetchException.class, () -> fetch(
                "HTTP/1.1 200 OK\r\n\r\n" + "x".repeat(JdkHttpFeedFetcher.MAX_RESPONSE_BYTES + 1),
                "https://example.org/feed"));
        // chunked inválido
        assertThrows(FeedFetchException.class, () -> fetch(
                "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\nzz\r\n", "https://example.org/feed"));
        assertThrows(FeedFetchException.class, () -> fetch(
                "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n5\r\nabc", "https://example.org/feed"));
        assertThrows(FeedFetchException.class, () -> fetch(
                "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n5\r\nabcdeXX", "https://example.org/feed"));
        assertThrows(FeedFetchException.class, () -> fetch(
                "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n5\r\nabcde\rX", "https://example.org/feed"));
        assertThrows(FeedFetchException.class, () -> fetch(
                "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n"
                        + Integer.toHexString(JdkHttpFeedFetcher.MAX_RESPONSE_BYTES + 1) + "\r\n",
                "https://example.org/feed"));
        // trailers gigantes
        StringBuilder trailer = new StringBuilder(
                "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n0\r\n");
        for (int i = 0; i < 40; i++) trailer.append("X-T").append(i).append(": ").append("v".repeat(500)).append("\r\n");
        trailer.append("\r\n");
        assertThrows(FeedFetchException.class, () -> fetch(trailer.toString(), "https://example.org/feed"));
        assertThrows(FeedFetchException.class, () -> fetch(
                "HTTP/1.1 200 OK\nContent-Length: 2\n\nok", "https://example.org/feed"));
        assertThrows(FeedFetchException.class, () -> fetch("\nHTTP/1.1 200 OK\r\n\r\n",
                "https://example.org/feed"));
        assertEquals("ok", new String(fetch(
                "HTTP/1.1 200 OK\rX\r\nContent-Length: 2\r\n\r\nok", "https://example.org/feed"),
                StandardCharsets.UTF_8));
        // close do stream/TLS lançando (try-with-resources)
        var fetcherClose = new JdkHttpFeedFetcher(
                host -> new InetAddress[]{InetAddress.getByName("8.8.8.8")},
                (address, host, port) -> {
                    var tls = new FakeTls("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok");
                    tls.closeThrows = true;
                    return tls;
                });
        assertThrows(FeedFetchException.class, () -> fetcherClose.fetch(URI.create("https://example.org/feed")));
        // chunks demais
        StringBuilder chunks = new StringBuilder("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n");
        for (int i = 0; i <= 10_000; i++) chunks.append("1\r\na\r\n");
        chunks.append("0\r\n\r\n");
        assertThrows(FeedFetchException.class, () -> fetch(chunks.toString(), "https://example.org/feed"));
    }
}
