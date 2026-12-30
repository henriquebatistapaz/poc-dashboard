package dev.henrique.collectoroauth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.henrique.collectoroauth.api.ApiConfig;
import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class InstanciaPublicaTest {
    @ParameterizedTest
    @ValueSource(strings = {
        "0.0.0.1", "10.0.0.1", "127.0.0.1", "224.0.0.1", "100.64.0.1", "100.127.0.1", "169.254.1.1",
        "172.16.0.1", "172.31.0.1", "192.0.0.1", "192.0.2.1", "192.168.0.1", "198.18.0.1", "198.19.0.1",
        "198.51.100.1", "192.88.99.1", "203.0.113.1",
        "[::1]", "[fe80::1]", "[fe80::1%25inexistente0]", "[2001:1::1]", "[2001:db8::1]", "[2002::1]", "[3fff::1]"})
    void recusaEnderecoNaoPublico(String host) {
        assertThrows(IllegalArgumentException.class, () -> MastodonConfig.originOf(URI.create("https://" + host)));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "8.8.8.8", "100.63.0.1", "100.128.0.1", "169.253.1.1", "172.15.0.1", "172.32.0.1", "192.0.1.1", "192.1.0.1",
        "198.17.0.1", "198.51.99.1", "198.52.100.1", "192.88.98.1", "203.1.113.1", "203.0.112.1",
        "[2606:4700::1]", "[2001:4860::1]", "[2001:d00::1]", "[2003::1]", "[3ffe::1]", "[3fff:1000::1]", "[2101::1]"})
    void aceitaEnderecoPublico(String host) {
        assertEquals("https://" + host, MastodonConfig.originOf(URI.create("https://" + host)));
    }

    @Test
    void toStringDaAutorizacaoNaoMostraAQuery() {
        var pedido = new MastodonOAuthClient.AuthorizationRequest(
                URI.create("https://mastodon.social/oauth/authorize?state=segredo"), "segredo", "verificador");
        assertEquals("AuthorizationRequest[url=https://mastodon.social/oauth/authorize, state=***, codeVerifier=***]",
                pedido.toString());
        assertFalse(pedido.toString().contains("segredo"));
    }

    @Test
    void falhaClaraSemOAlgoritmoDoPkce() {
        assertThrows(MastodonException.class, () -> MastodonOAuthClient.codeChallenge("v", "INEXISTENTE"));
    }

    @Test
    void recusaRedirectUriGrandeDemais() {
        var client = new MastodonOAuthClient(URI.create("https://mastodon.social"));
        assertThrows(IllegalArgumentException.class,
                () -> client.registerApp("app", "https://e.com/" + "a".repeat(2_048)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ftp://e.com/", "https://u:p@e.com/", "/relativo"})
    void recusaFrontendInvalido(String frontend) {
        assertThrows(IllegalArgumentException.class,
                () -> new ApiConfig(1, frontend, "http://127.0.0.1/", false, Duration.ofHours(1)));
    }

    @Test
    void aceitaFrontendHttps() {
        assertEquals("https://e.com",
                new ApiConfig(1, "https://e.com/", "http://127.0.0.1/", false, Duration.ofHours(1)).frontendOrigin());
    }
}
