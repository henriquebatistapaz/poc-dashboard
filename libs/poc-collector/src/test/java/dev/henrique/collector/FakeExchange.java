package dev.henrique.collector;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpContext;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpPrincipal;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * HttpExchange em processo para testar o handler da API sem abrir TCP
 * (equivalente às chamadas localhost usadas antes, que esta VM intercepta).
 */
public final class FakeExchange extends HttpExchange {
    private final String method;
    private final URI uri;
    private final Headers requestHeaders = new Headers();
    private final Headers responseHeaders = new Headers();
    private final byte[] requestBody;
    private final ByteArrayOutputStream responseBody = new ByteArrayOutputStream();
    private final Map<String, Object> attributes = new HashMap<>();
    public int status = -1;
    long responseLength = -2;

    FakeExchange(String method, String pathAndQuery, String authorization, String body) {
        this.method = method;
        this.uri = URI.create(pathAndQuery);
        if (authorization != null) requestHeaders.set("Authorization", authorization);
        this.requestBody = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
    }

    public static FakeExchange call(CollectorApiServer api, String method, String pathAndQuery,
                             String authorization, String body) throws Exception {
        FakeExchange exchange = new FakeExchange(method, pathAndQuery, authorization, body);
        api.handle(exchange);
        return exchange;
    }

    public String bodyText() {
        return responseBody.toString(StandardCharsets.UTF_8);
    }

    @Override public Headers getRequestHeaders() { return requestHeaders; }
    @Override public Headers getResponseHeaders() { return responseHeaders; }
    @Override public URI getRequestURI() { return uri; }
    @Override public String getRequestMethod() { return method; }
    @Override public HttpContext getHttpContext() { return null; }
    @Override public void close() { }
    @Override public InputStream getRequestBody() { return new ByteArrayInputStream(requestBody); }
    @Override public OutputStream getResponseBody() { return responseBody; }
    @Override public void sendResponseHeaders(int status, long length) {
        this.status = status;
        this.responseLength = length;
    }
    @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
    @Override public int getResponseCode() { return status; }
    @Override public InetSocketAddress getLocalAddress() { return new InetSocketAddress("127.0.0.1", 0); }
    @Override public String getProtocol() { return "HTTP/1.1"; }
    @Override public Object getAttribute(String name) { return attributes.get(name); }
    @Override public void setAttribute(String name, Object value) { attributes.put(name, value); }
    @Override public void setStreams(InputStream input, OutputStream output) { }
    @Override public HttpPrincipal getPrincipal() { return null; }
}
