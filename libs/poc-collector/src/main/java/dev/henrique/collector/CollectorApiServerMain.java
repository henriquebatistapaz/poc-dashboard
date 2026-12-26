package dev.henrique.collector;

import dev.henrique.collector.feed.JdkHttpFeedFetcher;
import dev.henrique.collector.feed.RssFeedParser;
import dev.henrique.collector.service.CollectorScheduler;
import dev.henrique.collector.service.CollectorStateStore;
import dev.henrique.collector.service.SecretBox;
import dev.henrique.collector.source.CollectorService;
import dev.henrique.collector.source.GoogleNewsCollector;
import dev.henrique.collector.source.SourceRegistry;
import dev.henrique.collector.source.WordPressFeedCollector;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Instant;

/** Entrypoint do servidor; lógica em {@link CollectorApiServer}. Excluído da cobertura (declarado no pom). */
public final class CollectorApiServerMain {
    private CollectorApiServerMain() { }

    public static void main(String[] args) throws Exception {
        CollectorApiServer.Config config = CollectorApiServer.configFrom(System.getenv());
        var fetcher = new JdkHttpFeedFetcher();
        var parser = new RssFeedParser();
        var registry = new SourceRegistry();
        var collector = new CollectorService(registry,
                new GoogleNewsCollector(fetcher, parser),
                new WordPressFeedCollector(fetcher, parser));
        SecretBox secretBox = SecretBox.fromEnvironment(config.secretKey());
        InetAddress address = InetAddress.getByName(config.bind());
        var store = new CollectorStateStore(config.dataFile());
        var scheduler = new CollectorScheduler(collector, store, secretBox, config.retentionDays());
        var api = new CollectorApiServer(new InetSocketAddress(address, config.port()), collector, store,
                secretBox, config.apiKey(), config.retentionDays());
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            scheduler.close();
            api.close();
        }));
        store.deleteExpired(Instant.now().minusSeconds(config.retentionDays() * 86_400));
        scheduler.start();
        api.start();
    }
}
