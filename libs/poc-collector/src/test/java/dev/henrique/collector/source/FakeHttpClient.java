package dev.henrique.collector.source;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPOutputStream;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;

/**
 * Transporte HTTP em processo para os testes dos coletores REST: registra a
 * requisição e devolve a resposta configurada, sem abrir TCP (equivalente ao
 * servidor local usado antes, que esta VM intercepta).
 */
final class FakeHttpClient extends HttpClient {
    String response = "[]";
    int responseCode = 200;
    String contentEncoding;
    String contentType = "application/json";
    boolean delayResponse;
    final AtomicInteger requests = new AtomicInteger();
    final Map<String, String> routes = new LinkedHashMap<>();
    String requestPath;
    String acceptHeader;

    RestJsonClient client(URI endpoint) {
        return new RestJsonClient(endpoint, this, new ObjectMapper());
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler)
            throws IOException {
        requests.incrementAndGet();
        String path = request.uri().getRawPath();
        requestPath = request.uri().getRawQuery() == null ? path : path + "?" + request.uri().getRawQuery();
        acceptHeader = request.headers().firstValue("Accept").orElse(null);
        if (delayResponse) throw new HttpTimeoutException("request timed out");
        String text = response;
        int best = -1;
        for (Map.Entry<String, String> route : routes.entrySet()) {
            if (path.startsWith(route.getKey()) && route.getKey().length() > best) {
                best = route.getKey().length();
                text = route.getValue();
            }
        }
        byte[] body = text.getBytes(StandardCharsets.UTF_8);
        Map<String, List<String>> headers = new LinkedHashMap<>();
        if (contentType != null) headers.put("Content-Type", List.of(contentType));
        if ("gzip".equals(contentEncoding)) {
            body = gzip(body);
            headers.put("Content-Encoding", List.of("gzip"));
        } else if (contentEncoding != null) {
            headers.put("Content-Encoding", List.of(contentEncoding));
        }
        byte[] payload = body;
        int status = responseCode;
        return new HttpResponse<>() {
            @Override public int statusCode() { return status; }
            @Override public HttpRequest request() { return request; }
            @Override public Optional<HttpResponse<T>> previousResponse() { return Optional.empty(); }
            @Override public HttpHeaders headers() { return HttpHeaders.of(headers, (a, b) -> true); }
            @Override public T body() { return (T) new ByteArrayInputStream(payload); }
            @Override public Optional<SSLSession> sslSession() { return Optional.empty(); }
            @Override public URI uri() { return request.uri(); }
            @Override public Version version() { return Version.HTTP_1_1; }
        };
    }

    private static byte[] gzip(byte[] bytes) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(output)) { gzip.write(bytes); }
        return output.toByteArray();
    }

    @Override public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest r, HttpResponse.BodyHandler<T> h) { return null; }
    @Override public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest r, HttpResponse.BodyHandler<T> h, HttpResponse.PushPromiseHandler<T> p) { return null; }
    @Override public Optional<CookieHandler> cookieHandler() { return Optional.empty(); }
    @Override public Optional<Duration> connectTimeout() { return Optional.empty(); }
    @Override public Redirect followRedirects() { return Redirect.NEVER; }
    @Override public Optional<ProxySelector> proxy() { return Optional.empty(); }
    @Override public SSLContext sslContext() { return null; }
    @Override public SSLParameters sslParameters() { return null; }
    @Override public Optional<Authenticator> authenticator() { return Optional.empty(); }
    @Override public Version version() { return Version.HTTP_1_1; }
    @Override public Optional<Executor> executor() { return Optional.empty(); }
}
