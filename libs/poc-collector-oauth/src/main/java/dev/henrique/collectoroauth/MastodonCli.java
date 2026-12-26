package dev.henrique.collectoroauth;

import java.net.URI;
import java.util.Arrays;
import java.util.List;

/**
 * Uso: MASTODON_ACCESS_TOKEN=... java -jar poc-collector-oauth.jar "termo de busca" [limite]
 * MASTODON_INSTANCE é opcional (padrão https://mastodon.social). O token vem só do ambiente.
 */
public final class MastodonCli {
    private static final String DEFAULT_INSTANCE = "https://mastodon.social";

    private MastodonCli() {
    }

    interface Searcher { List<MastodonPost> search(String query, int limit); }

    static int run(String[] args, java.util.Map<String, String> env, java.io.PrintStream out,
                   java.io.PrintStream err, java.util.function.Function<MastodonConfig, Searcher> factory) {
        if (args.length == 0) {
            err.println("Uso: informe o termo de busca. Ex.: \"open data\" 20");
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
            List<MastodonPost> posts = factory.apply(config).search(query, limit);
            for (MastodonPost post : posts) {
                out.println(post.id() + "\t" + post.createdAt() + "\t" + post.url() + "\t" + oneLine(post.text()));
            }
            out.println("Total: " + posts.size());
            return 0;
        } catch (IllegalArgumentException | MastodonException exception) {
            err.println("Erro: " + exception.getMessage());
            return 1;
        }
    }

    static MastodonConfig configFromEnvironment(java.util.Map<String, String> env) {
        String instance = env.getOrDefault("MASTODON_INSTANCE", DEFAULT_INSTANCE);
        String token = env.get("MASTODON_ACCESS_TOKEN");
        return new MastodonConfig(URI.create(instance), token);
    }

    private static String oneLine(String text) {
        return text == null ? "" : text.replace('\n', ' ').replace('\t', ' ');
    }
}
