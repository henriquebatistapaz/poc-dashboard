package dev.henrique.collectoroauth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import dev.henrique.collectoroauth.api.ApiConfig;
import dev.henrique.collectoroauth.api.ApiServer;
import dev.henrique.collectoroauth.api.MastodonBackend;
import dev.henrique.collectoroauth.api.SessionStore;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Fecha os ramos que faltavam para 100% linha+branch: main do CLI, posts
 * públicos impressos, data inválida, erro de rede/close no OAuth/escrita,
 * redirect sem host, parâmetro obrigatório ausente/em branco, método errado
 * no login, JSON malformado (400) e erro interno (500) sem vazar token.
 * Só mocks/fixtures locais; nenhum OAuth ou serviço real.
 */
class Cobertura100Test {

    @Test
    void cliMainSingleArgPublicPostsAndEnvironmentConfig() throws Exception {
        AtomicInteger exit = new AtomicInteger(-1);
        var originalExit = MastodonCli.exitHandler;
        MastodonCli.exitHandler = exit::set;
        try {
            MastodonCli.main(new String[0]);
        } finally {
            MastodonCli.exitHandler = originalExit;
        }
        assertEquals(2, exit.get());

        // configFromEnvironment() lê System.getenv: sem token no ambiente de
        // teste ele recusa; com token, devolve a config. A linha é a mesma.
        boolean tokenNoAmbiente = System.getenv("MASTODON_ACCESS_TOKEN") != null
                && !System.getenv("MASTODON_ACCESS_TOKEN").isBlank();
        try {
            assertNotNull(MastodonCli.configFromEnvironment());
            assertTrue(tokenNoAmbiente);
        } catch (IllegalArgumentException semToken) {
            assertFalse(tokenNoAmbiente);
        }

        HttpServer fake = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        fake.createContext("/api/v2/search", ex -> {
            byte[] b = ("{\"statuses\":["
                    + "{\"id\":\"1\",\"visibility\":\"public\",\"url\":\"https://m/1\","
                    + "\"content\":\"<p>linha1\\nlinha2\\tfim</p>\","
                    + "\"created_at\":\"2024-01-01T00:00:00Z\",\"account\":{\"acct\":\"ana\"}},"
                    + "{\"id\":\"2\",\"visibility\":\"public\",\"url\":\"https://m/2\","
                    + "\"content\":\"<p>sem data</p>\",\"created_at\":\"ontem\","
                    + "\"account\":{\"acct\":\"bob\"}}]}").getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, b.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(b);
            }
        });
        fake.start();
        PrintStream originalOut = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
            int code = MastodonCli.run(new String[] {"java"},
                    Map.of("MASTODON_INSTANCE", "http://127.0.0.1:" + fake.getAddress().getPort(),
                            "MASTODON_ACCESS_TOKEN", "tok-fixture"));
            assertEquals(0, code);
        } finally {
            System.setOut(originalOut);
            fake.stop(0);
        }
        String out = captured.toString(StandardCharsets.UTF_8);
        assertTrue(out.contains("linha1 linha2 fim"), out);
        assertTrue(out.contains("Total: 2"), out);
        assertFalse(out.contains("tok-fixture"), out);
    }

    @Test
    void oauthNetworkErrorRedirectWithoutHostAndNullLiteral() {
        var http = new OauthExtraCoverageTest.StubHttpClient();
        MastodonOAuthClient oauth = new MastodonOAuthClient("https://mastodon.social", http);
        var app = new MastodonOAuthClient.OAuthApp("cid", "csec", "http://127.0.0.1/cb");

        assertThrows(IllegalArgumentException.class, () -> oauth.registerApp("app", "http:///cb"));
        assertThrows(IllegalArgumentException.class, () -> oauth.registerApp("app", "http:cb"));

        http.ioErr = new IOException("rede");
        MastodonException rede = assertThrows(MastodonException.class,
                () -> oauth.exchangeCode(app, "code1"));
        assertTrue(rede.getMessage().contains("rede"), rede.getMessage());
        http.ioErr = null;

        http.status = 200;
        http.body = "null".getBytes(StandardCharsets.UTF_8);
        assertThrows(MastodonException.class, () -> oauth.exchangeCode(app, "code1"));
    }

    @Test
    void searchInvalidDateNullLiteralAndWriteCloseErrors() throws Exception {
        MastodonConfig cfg = new MastodonConfig(URI.create("https://mastodon.social"), "tok-fixture");
        var http = new OauthExtraCoverageTest.StubHttpClient();
        MastodonSearchService search = new MastodonSearchService(cfg, http);

        List<MastodonPost> posts = search.parse(
                ("{\"statuses\":[{\"id\":\"9\",\"visibility\":\"public\","
                        + "\"created_at\":\"ontem\",\"content\":\"<p>oi</p>\"}]}")
                        .getBytes(StandardCharsets.UTF_8));
        assertEquals(1, posts.size());
        assertNull(posts.get(0).createdAt());
        assertThrows(MastodonException.class,
                () -> search.parse("null".getBytes(StandardCharsets.UTF_8)));

        MastodonWriteService write = new MastodonWriteService(cfg, http);
        http.status = 200;
        http.body = "null".getBytes(StandardCharsets.UTF_8);
        assertThrows(MastodonException.class, () -> write.delete("123"));

        // Falha ao fechar corpo já lido não muda o resultado.
        http.body = "{\"favourited\":true}".getBytes(StandardCharsets.UTF_8);
        http.closeErr = true;
        assertTrue(write.favourite("123"));

        // Nem mascara o erro primário (resposta grande demais).
        http.body = new byte[MastodonWriteService.MAX_RESPONSE_BYTES + 10];
        MastodonException primario = assertThrows(MastodonException.class, () -> write.delete("123"));
        assertTrue(primario.getMessage().contains("maior"), primario.getMessage());
        http.closeErr = false;
    }

    @Test
    void apiRequiredParamLoginMethodMalformedJsonAndInternalError() throws Exception {
        ApiConfig config = new ApiConfig(0, "http://localhost:5173/", "http://127.0.0.1/cb",
                false, Duration.ofHours(1));
        HttpClient client = HttpClient.newHttpClient();

        ApiServer api = new ApiServer(config,
                new MastodonBackend(new SessionStore(Duration.ofHours(1)), config.redirectUri()));
        api.start();
        String base = "http://127.0.0.1:" + api.port();
        try {
            assertEquals(404, send(client, "DELETE", base + "/api/oauth/login", null, null)
                    .statusCode());
            HttpResponse<String> semInstance = send(client, "GET", base + "/api/oauth/login",
                    null, null);
            assertEquals(400, semInstance.statusCode());
            assertTrue(semInstance.body().contains("instance"), semInstance.body());
            assertEquals(400, send(client, "GET", base + "/api/oauth/login?instance=%20",
                    null, null).statusCode());

            HttpResponse<String> malformado = client.send(HttpRequest.newBuilder(
                            URI.create(base + "/api/statuses"))
                    .POST(HttpRequest.BodyPublishers.ofString("{"))
                    .header("X-Requested-With", "1")
                    .header("Cookie", "poc_sid=qualquer")
                    .header("Content-Type", "application/json")
                    .build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(400, malformado.statusCode());
            assertTrue(malformado.body().contains("JSON"), malformado.body());
        } finally {
            api.close();
        }

        // Erro interno: SessionStore sem TTL estoura ao criar a sessão depois
        // da troca de código no Mastodon falso -> 500 genérico, sem token.
        HttpServer fake = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        fake.createContext("/oauth/token", ex -> {
            byte[] b = "{\"access_token\":\"tok-segredo-fixture\"}"
                    .getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, b.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(b);
            }
        });
        fake.start();
        try {
            SessionStore semTtl = new SessionStore(null);
            String origin = "http://127.0.0.1:" + fake.getAddress().getPort();
            semTtl.putPending("state1",
                    new MastodonOAuthClient.OAuthApp("cid", "csec", "http://127.0.0.1/cb"), origin, "verifier");
            ApiServer api2 = new ApiServer(config, new MastodonBackend(semTtl, config.redirectUri()));
            api2.start();
            try {
                HttpResponse<String> erro = send(client, "GET",
                        "http://127.0.0.1:" + api2.port() + "/api/oauth/callback?code=abc&state=state1",
                        null, null);
                assertEquals(500, erro.statusCode());
                assertTrue(erro.body().contains("Erro interno"), erro.body());
                assertFalse(erro.body().contains("tok-segredo-fixture"), erro.body());
            } finally {
                api2.close();
            }
        } finally {
            fake.stop(0);
        }
    }

    private static HttpResponse<String> send(HttpClient client, String method, String url,
            String cookie, String body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url));
        if (cookie != null) builder.header("Cookie", cookie);
        builder.method(method, body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body));
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }
}
