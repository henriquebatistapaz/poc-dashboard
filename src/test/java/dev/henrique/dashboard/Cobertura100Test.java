package dev.henrique.dashboard;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import dev.henrique.collectorrunner.integration.CollectedItemInput;
import dev.henrique.collectorrunner.integration.CollectionRunner;
import dev.henrique.collectorrunner.integration.CollectionSource;
import dev.henrique.dashboard.domain.CollectionRun;
import dev.henrique.dashboard.domain.MastodonApp;
import dev.henrique.dashboard.domain.MastodonConnection;
import dev.henrique.dashboard.domain.MastodonOauthState;
import dev.henrique.dashboard.integration.CollectedItemOutbox;
import dev.henrique.dashboard.repository.CollectedItemRepository;
import dev.henrique.dashboard.repository.CollectionRunRepository;
import dev.henrique.dashboard.repository.MastodonAppRepository;
import dev.henrique.dashboard.repository.MastodonConnectionRepository;
import dev.henrique.dashboard.repository.MastodonOauthStateRepository;
import dev.henrique.dashboard.service.CollectionRunService;
import dev.henrique.dashboard.service.MastodonIntegrationService;
import dev.henrique.dashboard.service.ScheduleInputCipher;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/** Cobertura 100%: branches restantes de Mastodon, outbox e collection run. */
class Cobertura100Test {
    private static final String INSTANCE = "http://127.0.0.1:9";

    private record Fixture(MastodonAppRepository apps, MastodonOauthStateRepository states,
            MastodonConnectionRepository connections, ScheduleInputCipher cipher,
            CollectedItemRepository items, MastodonIntegrationService svc) {}

    private Fixture fixture(String returnUrl) {
        var apps = mock(MastodonAppRepository.class);
        var states = mock(MastodonOauthStateRepository.class);
        var connections = mock(MastodonConnectionRepository.class);
        var cipher = mock(ScheduleInputCipher.class);
        var items = mock(CollectedItemRepository.class);
        when(cipher.isConfigured()).thenReturn(true);
        when(cipher.decrypt(anyString())).thenAnswer(inv -> "plain:" + inv.getArgument(0));
        when(cipher.encrypt(anyString())).thenAnswer(inv -> "enc:" + inv.getArgument(0));
        var svc = new MastodonIntegrationService(apps, states, connections, cipher, items,
                INSTANCE, "http://localhost:8084/", returnUrl);
        return new Fixture(apps, states, connections, cipher, items, svc);
    }

    private static FakeHttp fake(Map<String, String> bodies) {
        return new FakeHttp(request -> {
            String json = bodies.getOrDefault(request.uri().getPath(), "{}");
            return new FakeHttp.Reply(200, json.getBytes(StandardCharsets.UTF_8),
                    Map.of("Content-Type", List.of("application/json")));
        });
    }

    @Test
    void startSemHttpComAppExistente() {
        var f = fixture("http://localhost:8085/");
        when(f.apps().findById(INSTANCE)).thenReturn(Optional.of(
                new MastodonApp(INSTANCE, "cid", "enc-secret", Instant.now())));
        var url = f.svc().startConnection("u1", INSTANCE);
        assertTrue(url.toString().contains("client_id=cid"));
    }

    @Test
    void registerAppConcorrente() {
        var f = fixture("http://localhost:8085/");
        f.svc().setHttpClient(fake(Map.of("/api/v1/apps",
                "{\"client_id\":\"cid\",\"client_secret\":\"csec\"}")));
        var existing = new MastodonApp(INSTANCE, "cid2", "enc2", Instant.now());
        when(f.apps().findById(INSTANCE)).thenReturn(Optional.empty(), Optional.of(existing));
        when(f.apps().saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("dup"));
        assertTrue(f.svc().startConnection("u1", INSTANCE).toString().contains("client_id=cid2"));
        // save falha e ninguém registrou: propaga
        var g = fixture("http://localhost:8085/");
        g.svc().setHttpClient(fake(Map.of("/api/v1/apps",
                "{\"client_id\":\"cid\",\"client_secret\":\"csec\"}")));
        when(g.apps().findById(INSTANCE)).thenReturn(Optional.empty());
        when(g.apps().saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("dup"));
        assertThrows(DataIntegrityViolationException.class, () -> g.svc().startConnection("u1", INSTANCE));
    }

    @Test
    void completeComConexaoExistenteEReturnSemQuery() {
        var f = fixture("http://localhost:8085/painel");
        f.svc().setHttpClient(fake(Map.of("/oauth/token", "{\"access_token\":\"tok\"}")));
        when(f.states().findById("st")).thenReturn(Optional.of(
                new MastodonOauthState("st", "u1", INSTANCE, Instant.now().plusSeconds(300))));
        when(f.apps().findById(INSTANCE)).thenReturn(Optional.of(
                new MastodonApp(INSTANCE, "cid", "enc-secret", Instant.now())));
        var existing = new MastodonConnection("u1", INSTANCE, "enc-old", Instant.now());
        when(f.connections().findById("u1")).thenReturn(Optional.of(existing));
        assertEquals("http://localhost:8085/painel?mastodon=connected",
                f.svc().completeConnection("code", "st"));
        assertEquals("enc:tok", existing.getEncryptedAccessToken());
        var g = fixture("http://localhost:8085/painel?tab=1");
        g.svc().setHttpClient(fake(Map.of("/oauth/token", "{\"access_token\":\"tok\"}")));
        when(g.states().findById("st")).thenReturn(Optional.of(
                new MastodonOauthState("st", "u2", INSTANCE, Instant.now().plusSeconds(300))));
        when(g.apps().findById(INSTANCE)).thenReturn(Optional.of(
                new MastodonApp(INSTANCE, "cid", "enc-secret", Instant.now())));
        when(g.connections().findById("u2")).thenReturn(Optional.empty());
        assertEquals("http://localhost:8085/painel?tab=1&mastodon=connected",
                g.svc().completeConnection("code", "st"));
    }

    @Test
    void searchBranches() {
        var f = fixture("http://localhost:8085/");
        var connection = new MastodonConnection("u1", INSTANCE, "enc-tok", Instant.now());
        when(f.connections().findById("u1")).thenReturn(Optional.of(connection));
        // sem http injetado e query inválida: IllegalArgument antes da rede
        assertThrows(ResponseStatusException.class, () -> f.svc().search("u1", " ", 5));
        // com http: posts sem url, duplicado existente e duplicado concorrente
        String statuses = "{\"statuses\":["
                + "{\"id\":\"1\",\"visibility\":\"public\",\"account\":{\"acct\":\"a\"},"
                + "\"content\":\"sem url\",\"created_at\":\"2026-11-20T10:00:00Z\"},"
                + "{\"id\":\"2\",\"visibility\":\"public\",\"url\":\" \",\"uri\":\" \",\"account\":{\"acct\":\"b\"},"
                + "\"content\":\"url branca\",\"created_at\":\"2026-11-20T10:00:00Z\"},"
                + "{\"id\":\"3\",\"visibility\":\"public\",\"url\":\"https://m/3\",\"account\":{\"acct\":\"c\"},"
                + "\"content\":\"existente\",\"created_at\":\"2026-11-20T10:00:00Z\"},"
                + "{\"id\":\"4\",\"visibility\":\"public\",\"url\":\"https://m/4\",\"account\":{\"acct\":\"d\"},"
                + "\"content\":\"concorrente\",\"created_at\":\"2026-11-20T10:00:00Z\"}]}";
        f.svc().setHttpClient(fake(Map.of("/api/v2/search", statuses)));
        when(f.items().findExistingExternalIds(eq("mastodon-oauth"), any())).thenReturn(Set.of("3"));
        when(f.items().saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("dup"));
        var outcome = f.svc().search("u1", "java", 5);
        assertEquals(4, outcome.fetched());
        assertEquals(0, outcome.inserted());
        assertEquals(2, outcome.duplicates());
        // só posts sem url: fresh vazio
        String semUrl = "{\"statuses\":[{\"id\":\"9\",\"visibility\":\"public\","
                + "\"account\":{\"acct\":\"z\"},\"content\":\"x\","
                + "\"created_at\":\"2026-11-20T10:00:00Z\"}]}";
        f.svc().setHttpClient(fake(Map.of("/api/v2/search", semUrl)));
        var vazio = f.svc().search("u1", "java", 5);
        assertEquals(1, vazio.fetched());
        assertEquals(0, vazio.inserted());
    }

    @Test
    void postBranches() {
        var f = fixture("http://localhost:8085/");
        var connection = new MastodonConnection("u1", INSTANCE, "enc-tok", Instant.now());
        when(f.connections().findById("u1")).thenReturn(Optional.of(connection));
        // sem http injetado: cliente real para porta fechada -> 502
        assertThrows(ResponseStatusException.class, () -> f.svc().post("u1", "oi", "public"));
        // interrupção
        f.svc().setHttpClient(new FakeHttp(request -> { throw new InterruptedException("pare"); }));
        assertThrows(ResponseStatusException.class, () -> f.svc().post("u1", "oi", "public"));
        assertTrue(Thread.interrupted());
        // IOException
        f.svc().setHttpClient(new FakeHttp(request -> { throw new java.io.IOException("rede"); }));
        assertThrows(ResponseStatusException.class, () -> f.svc().post("u1", "oi", "public"));
    }

    @Test
    void outboxBranches() throws Exception {
        @SuppressWarnings("unchecked")
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        assertThrows(IllegalArgumentException.class, () -> new CollectedItemOutbox(
                mock(JdbcTemplate.class), kafka, new JsonMapper(), "topico", "x".repeat(257)));
        var record = CollectedItemOutbox.class.getDeclaredMethod("record",
                Connection.class, CollectedItemInput.class, Instant.class);
        record.setAccessible(true);
        for (String[] caso : new String[][]{{"rss", " "}, {"google-news", "Recife"}, {"RSS", "Recife"}}) {
            var outbox = new CollectedItemOutbox(mock(JdbcTemplate.class), kafka,
                    new JsonMapper(), "topico", caso[1]);
            Connection connection = mock(Connection.class);
            PreparedStatement sql = mock(PreparedStatement.class);
            when(connection.prepareStatement(anyString())).thenReturn(sql);
            record.invoke(outbox, connection,
                    new CollectedItemInput(caso[0], "id1", "Titulo", "https://example.org/1", null),
                    Instant.now());
            verify(sql).executeUpdate();
        }
    }

    @Test
    void collectionRunCausaAninhada() throws Exception {
        var repository = mock(CollectionRunRepository.class);
        var runner = mock(CollectionRunner.class);
        var service = new CollectionRunService(repository, runner,
                mock(ExecutorService.class), mock(ScheduleInputCipher.class));
        var run = new CollectionRun("RSS", Instant.now(), null, null);
        when(repository.findById(1L)).thenReturn(Optional.of(run));
        when(runner.run(any(), any())).thenThrow(
                new IllegalStateException("externa", new IllegalArgumentException("raiz")));
        var execute = CollectionRunService.class.getDeclaredMethod(
                "execute", Long.class, CollectionSource.class, String.class);
        execute.setAccessible(true);
        execute.invoke(service, 1L, CollectionSource.RSS, "https://example.org/feed");
        assertEquals(dev.henrique.dashboard.domain.RunStatus.FAILED, run.getStatus());
    }
}
