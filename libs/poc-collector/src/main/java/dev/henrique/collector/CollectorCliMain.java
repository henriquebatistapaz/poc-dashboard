package dev.henrique.collector;

import dev.henrique.collector.feed.JdkHttpFeedFetcher;
import dev.henrique.collector.feed.RssFeedParser;
import dev.henrique.collector.source.CollectorService;
import dev.henrique.collector.source.GoogleNewsCollector;
import dev.henrique.collector.source.SourceRegistry;
import dev.henrique.collector.source.WordPressFeedCollector;

/** Entrypoint do jar; lógica em {@link CollectorCli}. Excluído da cobertura (declarado no pom). */
public final class CollectorCliMain {
    private CollectorCliMain() { }

    public static void main(String[] args) {
        var fetcher = new JdkHttpFeedFetcher();
        var parser = new RssFeedParser();
        var service = new CollectorService(new SourceRegistry(),
                new GoogleNewsCollector(fetcher, parser),
                new WordPressFeedCollector(fetcher, parser));
        System.exit(CollectorCli.run(args, service, System.out, System.err));
    }
}
