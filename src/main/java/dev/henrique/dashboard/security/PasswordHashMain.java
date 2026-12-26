package dev.henrique.dashboard.security;

import java.util.Arrays;

/** Entrypoint interativo; lógica em {@link PasswordHashCli}. Excluído da cobertura (declarado no pom). */
public final class PasswordHashMain {
    private PasswordHashMain() { }

    public static void main(String[] args) {
        var console = System.console();
        if (console == null) throw new IllegalStateException("Run from an interactive terminal");
        char[] password = console.readPassword("Admin password: ");
        try {
            console.printf("%s%n", PasswordHashCli.hash(password));
        } finally {
            if (password != null) Arrays.fill(password, '\0');
        }
    }
}
