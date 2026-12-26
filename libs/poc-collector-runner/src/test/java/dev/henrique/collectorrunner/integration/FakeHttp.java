package dev.henrique.collectorrunner.integration;

import java.io.IOException;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Flow;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;

/** Cliente HTTP em processo: sem TCP, para os testes rodarem em qualquer sandbox. */
public final class FakeHttp extends HttpClient {
    public record Reply(int status, byte[] body, Map<String, List<String>> headers) {
        static Reply json(String body) { return new Reply(200, body.getBytes(StandardCharsets.UTF_8), Map.of()); }
    }
    public interface Handler { Reply handle(HttpRequest request) throws IOException, InterruptedException; }

    private final Handler handler;
    HttpRequest lastRequest;
    int requests;

    public FakeHttp(Handler handler) { this.handler = handler; }

    public static String bodyOf(HttpRequest request) {
        var publisher = request.bodyPublisher().orElse(null);
        if (publisher == null) return "";
        var out = new java.io.ByteArrayOutputStream();
        var done = new java.util.concurrent.CountDownLatch(1);
        publisher.subscribe(new Flow.Subscriber<>() {
            public void onSubscribe(Flow.Subscription sub) { sub.request(Long.MAX_VALUE); }
            public void onNext(ByteBuffer item) {
                byte[] bytes = new byte[item.remaining()]; item.get(bytes); out.writeBytes(bytes);
            }
            public void onError(Throwable t) { done.countDown(); }
            public void onComplete() { done.countDown(); }
        });
        try { done.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        return out.toString(StandardCharsets.UTF_8);
    }

    @Override public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> bodyHandler)
            throws IOException, InterruptedException {
        requests++;
        lastRequest = request;
        Reply reply = handler.handle(request);
        HttpHeaders headers = HttpHeaders.of(reply.headers(), (name, value) -> true);
        var subscriber = bodyHandler.apply(new HttpResponse.ResponseInfo() {
            public int statusCode() { return reply.status(); }
            public HttpHeaders headers() { return headers; }
            public HttpClient.Version version() { return HttpClient.Version.HTTP_1_1; }
        });
        subscriber.onSubscribe(new Flow.Subscription() {
            public void request(long n) {
                if (reply.body().length > 0) subscriber.onNext(List.of(ByteBuffer.wrap(reply.body())));
                subscriber.onComplete();
            }
            public void cancel() { }
        });
        T body = subscriber.getBody().toCompletableFuture().join();
        return new HttpResponse<>() {
            public int statusCode() { return reply.status(); }
            public HttpRequest request() { return request; }
            public Optional<HttpResponse<T>> previousResponse() { return Optional.empty(); }
            public HttpHeaders headers() { return headers; }
            public T body() { return body; }
            public Optional<javax.net.ssl.SSLSession> sslSession() { return Optional.empty(); }
            public URI uri() { return request.uri(); }
            public HttpClient.Version version() { return HttpClient.Version.HTTP_1_1; }
        };
    }

    @Override public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request,
            HttpResponse.BodyHandler<T> bodyHandler) {
        try { return CompletableFuture.completedFuture(send(request, bodyHandler)); }
        catch (Exception e) { return CompletableFuture.failedFuture(e); }
    }
    @Override public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request,
            HttpResponse.BodyHandler<T> bodyHandler, HttpResponse.PushPromiseHandler<T> push) {
        return sendAsync(request, bodyHandler);
    }
    @Override public Optional<CookieHandler> cookieHandler() { return Optional.empty(); }
    @Override public Optional<Duration> connectTimeout() { return Optional.empty(); }
    @Override public Redirect followRedirects() { return Redirect.NEVER; }
    @Override public Optional<ProxySelector> proxy() { return Optional.empty(); }
    @Override public SSLContext sslContext() { return null; }
    @Override public SSLParameters sslParameters() { return new SSLParameters(); }
    @Override public Optional<Authenticator> authenticator() { return Optional.empty(); }
    @Override public Version version() { return Version.HTTP_1_1; }
    @Override public Optional<Executor> executor() { return Optional.empty(); }
}
