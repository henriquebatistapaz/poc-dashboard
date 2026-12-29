package dev.henrique.collectoroauth;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Uso: MASTODON_ACCESS_TOKEN=... java -jar poc-collector-oauth.jar "termo de busca" [limite]
 * MASTODON_INSTANCE é opcional (padrão https://mastodon.social). O token vem só do ambiente.
 */
public final class MastodonCli {
    private static final String DEFAULT_INSTANCE = "https://mastodon.social";

    private MastodonCli() {
    }

    static java.util.function.IntConsumer exitHandler = System::exit;

    public static void main(String[] args) {
        exitHandler.accept(run(args, System.getenv()));
    }

    static int run(String[] args, Map<String, String> env) {
        if (args.length == 0) {
            System.err.println("Uso: informe o termo de busca. Ex.: \"open data\" 20");
            return 2;
        }
        int limit = 20;
        String query = args[0];
        if (args.length > 1) {
            try {
                limit = Integer.parseInt(args[args.length - 1]);
                query = String.join(" ", Arrays.asList(args).subList(0, args.length - 1));
            } catch (NumberFormatException ignored) {
                query = String.join(" ", args);
            }
        }
        try {
            MastodonConfig config = configFromEnvironment(env);
            List<MastodonPost> posts = new MastodonSearchService(config).searchPublicStatuses(query, limit);
            for (MastodonPost post : posts) {
                System.out.println(post.id() + "\t" + post.createdAt() + "\t" + post.url() + "\t" + oneLine(post.text()));
            }
            System.out.println("Total: " + posts.size());
            return 0;
        } catch (IllegalArgumentException | MastodonException exception) {
            System.err.println("Erro: " + exception.getMessage());
            return 1;
        }
    }

    static MastodonConfig configFromEnvironment() {
        return configFromEnvironment(System.getenv());
    }

    static MastodonConfig configFromEnvironment(Map<String, String> env) {
        String instance = env.getOrDefault("MASTODON_INSTANCE", DEFAULT_INSTANCE);
        String token = env.get("MASTODON_ACCESS_TOKEN");
        return new MastodonConfig(URI.create(instance), token);
    }

    private static String oneLine(String text) {
        return text == null ? "" : text.replace('\n', ' ').replace('\t', ' ');
    }
}
