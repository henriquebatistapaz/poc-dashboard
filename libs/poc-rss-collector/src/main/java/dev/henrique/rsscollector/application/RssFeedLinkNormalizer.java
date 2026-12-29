package dev.henrique.rsscollector.application;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Component;

/** Canonicalizes article links without discarding query parameters that may change the resource. */
@Component
public class RssFeedLinkNormalizer {
    private static final Set<String> TRACKING_PARAMETERS = Set.of(
            "fbclid", "gclid", "dclid", "msclkid", "mc_cid", "mc_eid", "yclid");

    public URI normalize(URI value) {
        if (value == null || value.getScheme() == null || value.getHost() == null
                || value.getUserInfo() != null
                || (!"http".equalsIgnoreCase(value.getScheme()) && !"https".equalsIgnoreCase(value.getScheme()))) {
            return null;
        }
        String scheme = value.getScheme().toLowerCase(Locale.ROOT);
        int port = value.getPort();
        if (("http".equals(scheme) && port == 80) || ("https".equals(scheme) && port == 443)) port = -1;
        String host = value.getHost().toLowerCase(Locale.ROOT);
        if (host.startsWith("[")) host = host.substring(1, host.length() - 1);
        String authority = host.contains(":") ? "[" + host + "]" : host;
        String query = normalizeQuery(value.getRawQuery());
        return URI.create(scheme + "://" + authority + (port < 0 ? "" : ":" + port) + value.getRawPath()
                + (query == null ? "" : "?" + query)).normalize();
    }

    private String normalizeQuery(String rawQuery) {
        if (rawQuery == null || rawQuery.isEmpty()) return null;
        List<String> kept = new ArrayList<>();
        for (String parameter : rawQuery.split("&", -1)) {
            String name = parameter.contains("=") ? parameter.substring(0, parameter.indexOf('=')) : parameter;
            String decodedName = URLDecoder.decode(name.replace("+", "%2B"), StandardCharsets.UTF_8)
                    .toLowerCase(Locale.ROOT);
            if (decodedName.startsWith("utm_") || TRACKING_PARAMETERS.contains(decodedName)) continue;
            kept.add(parameter);
        }
        return kept.isEmpty() ? null : String.join("&", kept);
    }
}
