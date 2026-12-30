package dev.henrique.dashboard;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.henrique.dashboard.domain.MastodonOauthState;
import dev.henrique.dashboard.repository.MastodonConnectionRepository;
import dev.henrique.dashboard.repository.MastodonOauthStateRepository;
import dev.henrique.dashboard.service.ScheduleInputCipher;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.jdbc.core.JdbcTemplate;
import dev.henrique.dashboard.domain.UserAccount;
import dev.henrique.dashboard.domain.UserRole;
import dev.henrique.dashboard.repository.UserAccountRepository;
import dev.henrique.dashboard.security.JwtConfiguration;

/** Fluxo completo de integração Mastodon com transporte falso em processo (sem TCP). */
@SpringBootTest
@AutoConfigureMockMvc
class MastodonIntegrationApiTest {
    private static final String GOOD_CODE = "good-code";
    private static final String USER_TOKEN = "user-token-A";
    private static volatile String lastStatusBody = "";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JwtEncoder encoder;
    @Autowired UserAccountRepository users;
    @Autowired MastodonConnectionRepository connections;
    @Autowired JdbcTemplate jdbc;
    @Autowired MastodonConnectionRepository connectionRows;
    @Autowired MastodonOauthStateRepository stateRows;
    @Autowired ScheduleInputCipher cipher;
    @Autowired dev.henrique.dashboard.service.MastodonIntegrationService service;

    @BeforeEach
    void fakeTransport() { service.setHttpClient(fakeMastodon()); }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("dashboard.mastodon.allowed-instances", () -> "http://127.0.0.1:9");
        registry.add("dashboard.schedule-key", () -> "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff");
        registry.add("dashboard.jwt-secret", () -> "integration-test-secret-at-least-32-bytes");
        registry.add("dashboard.admin-email", () -> "admin@example.org");
        registry.add("dashboard.admin-password-hash", () -> new BCryptPasswordEncoder(4).encode("test-password"));
    }

    private String instance() {
        return "http://127.0.0.1:9";
    }

    private String token(String subject) {
        // O token só vale para usuário existente, e o papel vem do banco.
        users.findByEmailIgnoreCase(subject).orElseGet(() ->
                users.save(new UserAccount(subject, "sem-login", UserRole.OPERATOR)));
        Instant now = Instant.now();
        var claims = JwtClaimsSet.builder().issuer(JwtConfiguration.ISSUER).subject(subject)
                .issuedAt(now).expiresAt(now.plusSeconds(900)).claim("scope", "items:read collections:write").build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
    }

    private String connectAndGetState(String bearer) throws Exception {
        var result = mvc.perform(post("/v1/integrations/mastodon/connect")
                        .header("Authorization", "Bearer " + bearer).contentType("application/json")
                        .content("{\"instance\":\"" + instance() + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.authorizationUrl").isString()).andReturn();
        String url = json.readTree(result.getResponse().getContentAsString()).path("authorizationUrl").asText();
        return query(url).get("state");
    }

    private String callback(String code, String state) throws Exception {
        MvcResult result = mvc.perform(get("/v1/integrations/mastodon/callback").param("code", code).param("state", state))
                .andExpect(status().isFound()).andReturn();
        return result.getResponse().getHeader("Location");
    }

    @Test
    void connectRejectsNonAllowlistedInstanceAndRequiresAuthentication() throws Exception {
        mvc.perform(post("/v1/integrations/mastodon/connect").contentType("application/json")
                .content("{\"instance\":\"" + instance() + "\"}")).andExpect(status().isUnauthorized());
        mvc.perform(post("/v1/integrations/mastodon/connect").header("Authorization", "Bearer " + token("owner@example.org"))
                .contentType("application/json").content("{\"instance\":\"https://evil.example\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void searchBeforeConnectingIsConflict() throws Exception {
        mvc.perform(post("/v1/integrations/mastodon/search").header("Authorization", "Bearer " + token("nobody@example.org"))
                .contentType("application/json").content("{\"query\":\"java\"}")).andExpect(status().isConflict());
    }

    @Test
    void oauthConnectionSearchAndDeduplicationWork() throws Exception {
        String owner = "owner@example.org";
        String bearer = token(owner);
        mvc.perform(get("/v1/integrations/mastodon/connection").header("Authorization", "Bearer " + bearer))
                .andExpect(jsonPath("$.connected").value(false));

        String state = connectAndGetState(bearer);
        String invalid = callback(GOOD_CODE, "forged-state");
        assertTrue(invalid.contains("mastodon=error"), invalid);

        String ok = callback(GOOD_CODE, state);
        assertTrue(ok.contains("mastodon=connected"), ok);
        assertTrue(callback(GOOD_CODE, state).contains("mastodon=error"), "state must be single use");

        mvc.perform(get("/v1/integrations/mastodon/connection").header("Authorization", "Bearer " + bearer))
                .andExpect(jsonPath("$.connected").value(true)).andExpect(jsonPath("$.instance").value(instance()));
        assertFalse(connections.findById(owner).orElseThrow().getEncryptedAccessToken().contains(USER_TOKEN),
                "access token must be stored encrypted");

        var first = mvc.perform(post("/v1/integrations/mastodon/search").header("Authorization", "Bearer " + bearer)
                .contentType("application/json").content("{\"query\":\"java\",\"limit\":5}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.fetched").value(2))
                .andExpect(jsonPath("$.inserted").value(2)).andReturn();
        assertEquals(2, json.readTree(first.getResponse().getContentAsString()).path("inserted").asInt());
        mvc.perform(post("/v1/integrations/mastodon/search").header("Authorization", "Bearer " + bearer)
                .contentType("application/json").content("{\"query\":\"java\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.inserted").value(0))
                .andExpect(jsonPath("$.duplicates").value(2));
        Integer stored = jdbc.queryForObject("select count(*) from collected_item where source = 'mastodon-oauth'", Integer.class);
        assertEquals(2, stored);
    }

    @Test
    void connectionBelongsOnlyToItsOwnUser() throws Exception {
        mvc.perform(get("/v1/integrations/mastodon/connection").header("Authorization", "Bearer " + token("stranger@example.org")))
                .andExpect(jsonPath("$.connected").value(false));
        mvc.perform(post("/v1/integrations/mastodon/search").header("Authorization", "Bearer " + token("stranger@example.org"))
                .contentType("application/json").content("{\"query\":\"java\"}")).andExpect(status().isConflict());
    }

    @Test
    void disconnectRemovesConnection() throws Exception {
        String owner = "leaver@example.org";
        String bearer = token(owner);
        String state = connectAndGetState(bearer);
        assertTrue(callback(GOOD_CODE, state).contains("mastodon=connected"));
        assertTrue(connections.findById(owner).isPresent());
        mvc.perform(delete("/v1/integrations/mastodon/connection").header("Authorization", "Bearer " + bearer))
                .andExpect(status().isNoContent());
        mvc.perform(get("/v1/integrations/mastodon/connection").header("Authorization", "Bearer " + bearer))
                .andExpect(jsonPath("$.connected").value(false));
        mvc.perform(post("/v1/integrations/mastodon/search").header("Authorization", "Bearer " + bearer)
                .contentType("application/json").content("{\"query\":\"java\"}")).andExpect(status().isConflict());
    }

    @Test
    void authorizationUrlCarriesClientRedirectScopeAndState() throws Exception {
        String url = mvc.perform(post("/v1/integrations/mastodon/connect")
                        .header("Authorization", "Bearer " + token("scope-check@example.org"))
                        .contentType("application/json").content("{\"instance\":\"" + instance() + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        Map<String, String> params = query(json.readTree(url).path("authorizationUrl").asText());
        assertEquals("cid", params.get("client_id"));
        assertTrue(params.get("redirect_uri").endsWith("/v1/integrations/mastodon/callback"));
        assertEquals("read:search write:statuses write:favourites", params.get("scope"));
        assertFalse(params.get("state").isBlank());
    }

    @Test
    void expiredStateIsRejected() throws Exception {
        stateRows.save(new MastodonOauthState("expired-state-value", "expiry@example.org", instance(),
                Instant.now().minusSeconds(60)));
        String result = callback(GOOD_CODE, "expired-state-value");
        assertTrue(result.contains("mastodon=error"), result);
        assertFalse(connectionRows.findById("expiry@example.org").isPresent());
    }

    @Test
    void revokedTokenAtMastodonReturnsBadGatewayWithoutLeakingToken() throws Exception {
        String owner = "revoked@example.org";
        String bearer = token(owner);
        assertTrue(callback(GOOD_CODE, connectAndGetState(bearer)).contains("mastodon=connected"));
        var row = connectionRows.findById(owner).orElseThrow();
        row.replaceToken(row.getInstance(), cipher.encrypt("revoked-token"), Instant.now());
        connectionRows.save(row);
        var result = mvc.perform(post("/v1/integrations/mastodon/search").header("Authorization", "Bearer " + bearer)
                        .contentType("application/json").content("{\"query\":\"java\"}"))
                .andExpect(status().isBadGateway()).andReturn();
        assertFalse(result.getResponse().getContentAsString().contains("revoked-token"));
    }

    @Test
    void postPublishesUnlistedStatusWithTheUserToken() throws Exception {
        String owner = "poster@example.org";
        String bearer = token(owner);
        assertTrue(callback(GOOD_CODE, connectAndGetState(bearer)).contains("mastodon=connected"));
        mvc.perform(post("/v1/integrations/mastodon/post").header("Authorization", "Bearer " + bearer)
                        .contentType("application/json").content("{\"text\":\"Teste de integração\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.url").value("https://mastodon.example/@me/900"));
        assertTrue(lastStatusBody.contains("visibility=unlisted"), lastStatusBody);
        assertTrue(lastStatusBody.contains("status=Teste+de+integra%C3%A7%C3%A3o"), lastStatusBody);
    }

    @Test
    void postCanBePublicWhenRequestedAndRejectsUnknownVisibility() throws Exception {
        String owner = "public-poster@example.org";
        String bearer = token(owner);
        assertTrue(callback(GOOD_CODE, connectAndGetState(bearer)).contains("mastodon=connected"));
        mvc.perform(post("/v1/integrations/mastodon/post").header("Authorization", "Bearer " + bearer)
                        .contentType("application/json").content("{\"text\":\"Público\",\"visibility\":\"public\"}"))
                .andExpect(status().isOk());
        assertTrue(lastStatusBody.contains("visibility=public"), lastStatusBody);
        mvc.perform(post("/v1/integrations/mastodon/post").header("Authorization", "Bearer " + bearer)
                        .contentType("application/json").content("{\"text\":\"x\",\"visibility\":\"private\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void postWithoutConnectionIsConflict() throws Exception {
        mvc.perform(post("/v1/integrations/mastodon/post").header("Authorization", "Bearer " + token("no-post@example.org"))
                .contentType("application/json").content("{\"text\":\"oi\"}")).andExpect(status().isConflict());
    }

    @Test
    void postRejectsMissingOrTooLongText() throws Exception {
        String bearer = token("validation-post@example.org");
        mvc.perform(post("/v1/integrations/mastodon/post").header("Authorization", "Bearer " + bearer)
                .contentType("application/json").content("{\"text\":\"  \"}")).andExpect(status().isBadRequest());
        mvc.perform(post("/v1/integrations/mastodon/post").header("Authorization", "Bearer " + bearer)
                .contentType("application/json").content("{}")).andExpect(status().isBadRequest());
        mvc.perform(post("/v1/integrations/mastodon/post").header("Authorization", "Bearer " + bearer)
                .contentType("application/json").content("{\"text\":\"" + "x".repeat(501) + "\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void postRejectedByMastodonReturnsBadGatewayWithoutLeakingToken() throws Exception {
        String owner = "post-revoked@example.org";
        String bearer = token(owner);
        assertTrue(callback(GOOD_CODE, connectAndGetState(bearer)).contains("mastodon=connected"));
        var row = connectionRows.findById(owner).orElseThrow();
        row.replaceToken(row.getInstance(), cipher.encrypt("revoked-token"), Instant.now());
        connectionRows.save(row);
        var result = mvc.perform(post("/v1/integrations/mastodon/post").header("Authorization", "Bearer " + bearer)
                        .contentType("application/json").content("{\"text\":\"oi\"}"))
                .andExpect(status().isBadGateway()).andReturn();
        assertFalse(result.getResponse().getContentAsString().contains("revoked-token"));
    }

    private static Map<String, String> query(String url) {
        Map<String, String> params = new java.util.HashMap<>();
        for (String pair : URI.create(url).getRawQuery().split("&")) {
            String[] kv = pair.split("=", 2);
            params.put(java.net.URLDecoder.decode(kv[0], StandardCharsets.UTF_8),
                    kv.length > 1 ? java.net.URLDecoder.decode(kv[1], StandardCharsets.UTF_8) : "");
        }
        return params;
    }

    private static FakeHttp fakeMastodon() {
        return new FakeHttp(request -> {
            String path = request.uri().getPath();
            String auth = request.headers().firstValue("Authorization").orElse(null);
            String body = FakeHttp.bodyOf(request);
            int status = 200;
            String json;
            switch (path) {
                case "/api/v1/apps" -> json = "{\"client_id\":\"cid\",\"client_secret\":\"csec\"}";
                case "/oauth/token" -> {
                    if (body.contains("code=" + GOOD_CODE)) json = "{\"access_token\":\"" + USER_TOKEN + "\"}";
                    else { status = 400; json = "{\"error\":\"invalid_grant\"}"; }
                }
                case "/api/v2/search" -> {
                    if (("Bearer " + USER_TOKEN).equals(auth)) {
                        json = "{\"statuses\":["
                                + "{\"id\":\"101\",\"visibility\":\"public\",\"url\":\"https://mastodon.example/@a/101\","
                                + "\"account\":{\"acct\":\"a\"},\"content\":\"<p>Java rocks</p>\",\"created_at\":\"2026-11-20T10:00:00Z\"},"
                                + "{\"id\":\"102\",\"visibility\":\"public\",\"url\":\"https://mastodon.example/@b/102\","
                                + "\"account\":{\"acct\":\"b\"},\"content\":\"Spring Boot\",\"created_at\":\"2026-11-21T10:00:00Z\"}"
                                + "]}";
                    } else { status = 401; json = "{\"error\":\"unauthorized\"}"; }
                }
                case "/api/v1/statuses" -> {
                    if (!("Bearer " + USER_TOKEN).equals(auth)) {
                        status = 401; json = "{\"error\":\"The access token is invalid\"}";
                    } else {
                        lastStatusBody = body;
                        json = "{\"id\":\"900\",\"url\":\"https://mastodon.example/@me/900\"}";
                    }
                }
                default -> { status = 404; json = "{}"; }
            }
            return new FakeHttp.Reply(status, json.getBytes(StandardCharsets.UTF_8),
                    Map.of("Content-Type", java.util.List.of("application/json")));
        });
    }
}
