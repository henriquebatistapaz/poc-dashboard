package dev.henrique.collector;

import dev.henrique.collector.feed.FeedItem;
import dev.henrique.collector.source.*;
import java.util.List;

public final class CollectorCli {
    private CollectorCli() { }

    static int run(String[] args, CollectorService service, java.io.PrintStream out, java.io.PrintStream err) {
        if (args.length < 1) {
            err.println("Usage: java -jar poc-collector.jar <google-news|wordpress|mastodon|lemmy|dev-to|hacker-news|stack-exchange|github|tabnews|wikipedia|gitlab|lobsters> [query]");
            return 2;
        }
        try {
            CollectorSource source = switch (args[0].toLowerCase()) {
                case "google-news" -> CollectorSource.GOOGLE_NEWS;
                case "wordpress" -> CollectorSource.WORDPRESS;
                case "mastodon" -> CollectorSource.MASTODON;
                case "lemmy" -> CollectorSource.LEMMY;
                case "dev-to" -> CollectorSource.DEV_TO;
                case "hacker-news" -> CollectorSource.HACKER_NEWS;
                case "stack-exchange" -> CollectorSource.STACK_EXCHANGE;
                case "github" -> CollectorSource.GITHUB;
                case "tabnews" -> CollectorSource.TABNEWS;
                case "wikipedia" -> CollectorSource.WIKIPEDIA;
                case "gitlab" -> CollectorSource.GITLAB;
                case "lobsters" -> CollectorSource.LOBSTERS;
                case "issuu" -> CollectorSource.ISSUU;
                default -> throw new IllegalArgumentException("Unknown or unavailable source.");
            };
            String input = switch (source) {
                case GOOGLE_NEWS, WORDPRESS, MASTODON, LEMMY, DEV_TO, HACKER_NEWS, STACK_EXCHANGE, GITHUB, TABNEWS,
                        WIKIPEDIA, GITLAB, LOBSTERS ->
                        String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length));
                default -> "";
            };
            List<FeedItem> items = service.collect(source, input);
            out.println(FeedItemJson.encode(items));
            return 0;
        } catch (RuntimeException e) {
            err.println(e.getMessage());
            return 1;
        }
    }
}
