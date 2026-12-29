package dev.henrique.collectoroauth;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;

/** Instância Mastodon e token de acesso. O token nunca aparece em mensagens nem em toString. */
public record MastodonConfig(URI instance, String accessToken) {

    public MastodonConfig {
        originOf(instance);
        if (accessToken == null || accessToken.isBlank()) {
            throw new IllegalArgumentException("Token de acesso Mastodon ausente.");
        }
    }

    /** Origem sem caminho (ex.: https://mastodon.social), após validar que a instância é segura. */
    public static String originOf(URI instance) {
        if (instance == null || instance.getHost() == null || instance.getUserInfo() != null) {
            throw new IllegalArgumentException("Instância Mastodon inválida.");
        }
        String scheme = instance.getScheme() == null ? "" : instance.getScheme().toLowerCase(Locale.ROOT);
        boolean https = "https".equals(scheme);
        boolean loopback = "http".equals(scheme) && isLoopback(instance.getHost());
        if (!https && !loopback) {
            throw new IllegalArgumentException("A instância Mastodon precisa usar HTTPS.");
        }
        int port = instance.getPort();
        if (https) {
            // A instância vem do usuário e o servidor faz POST nela (registro
            // de app/troca de código): nada de destino interno via HTTPS.
            if (port != -1 && port != 443) {
                throw new IllegalArgumentException("A instância Mastodon precisa usar a porta 443.");
            }
            requirePublicHost(instance.getHost());
        }
        return scheme + "://" + instance.getHost() + (port == -1 ? "" : ":" + port);
    }

    public String origin() {
        return originOf(instance);
    }

    @Override public String toString() {
        return "MastodonConfig[instance=" + origin() + ", accessToken=***]";
    }

    private static void requirePublicHost(String host) {
        String normalized = host.toLowerCase(Locale.ROOT);
        if (normalized.equals("localhost") || normalized.endsWith(".localhost")
                || normalized.endsWith(".local") || normalized.endsWith(".internal")) {
            throw new IllegalArgumentException("A instância Mastodon precisa ser pública.");
        }
        boolean ipLiteral = normalized.contains(":") || normalized.matches("[0-9.]+");
        if (!ipLiteral) return;
        String literal = normalized.startsWith("[")
                ? normalized.substring(1, normalized.length() - 1) : normalized;
        try {
            if (!isPublicAddress(InetAddress.getByName(literal))) {
                throw new IllegalArgumentException("A instância Mastodon precisa ser pública.");
            }
        } catch (UnknownHostException exception) {
            throw new IllegalArgumentException("A instância Mastodon precisa ser pública.");
        }
    }

    private static boolean isPublicAddress(InetAddress address) {
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            int a = Byte.toUnsignedInt(bytes[0]);
            int b = Byte.toUnsignedInt(bytes[1]);
            int c = Byte.toUnsignedInt(bytes[2]);
            return !(a == 0 || a == 10 || a == 127 || a >= 224 || (a == 100 && b >= 64 && b <= 127)
                    || (a == 169 && b == 254) || (a == 172 && b >= 16 && b <= 31)
                    || (a == 192 && ((b == 0 && (c == 0 || c == 2)) || b == 168))
                    || (a == 198 && (b == 18 || b == 19 || (b == 51 && c == 100)))
                    || (a == 192 && b == 88 && c == 99) || (a == 203 && b == 0 && c == 113));
        }
        int first = Byte.toUnsignedInt(bytes[0]);
        int second = Byte.toUnsignedInt(bytes[1]);
        int third = Byte.toUnsignedInt(bytes[2]);
        int fourth = Byte.toUnsignedInt(bytes[3]);
        boolean globalUnicast = (first & 0xE0) == 0x20;
        boolean protocolAssignment = first == 0x20 && second == 0x01 && (third & 0xFE) == 0;
        boolean documentation = first == 0x20 && second == 0x01 && third == 0x0D && fourth == 0xB8;
        boolean sixToFour = first == 0x20 && second == 0x02;
        boolean documentationV2 = first == 0x3F && second == 0xFF && (third & 0xF0) == 0;
        return globalUnicast && !protocolAssignment && !documentation && !sixToFour
                && !documentationV2;
    }

    private static boolean isLoopback(String host) {
        return "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host) || "::1".equals(host) || "[::1]".equals(host);
    }
}
