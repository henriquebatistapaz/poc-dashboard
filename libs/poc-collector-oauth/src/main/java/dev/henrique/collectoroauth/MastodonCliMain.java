package dev.henrique.collectoroauth;

/** Entrypoint do jar; lógica em {@link MastodonCli}. Excluído da cobertura (declarado no pom). */
public final class MastodonCliMain {
    private MastodonCliMain() { }

    public static void main(String[] args) {
        System.exit(MastodonCli.run(args, System.getenv(), System.out, System.err,
                config -> new MastodonSearchService(config)::searchPublicStatuses));
    }
}
