package dev.henrique.rsscollector.application;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import org.springframework.stereotype.Component;

@Component
public class RssFeedLinkValidator {
    interface DnsResolver { InetAddress[] resolve(String host) throws Exception; }
    private final DnsResolver resolver;
    public RssFeedLinkValidator() { this(InetAddress::getAllByName); }
    RssFeedLinkValidator(DnsResolver resolver) { this.resolver = resolver; }

    public boolean isValidFeedUrl(String value) {
        if (value == null || value.isBlank()) {
            return false;
        }
        try {
            URI uri = new URI(value.trim());
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null || uri.getUserInfo() != null
                    || uri.getFragment() != null) {
                return false;
            }
            if (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https")) {
                return false;
            }
            return isPublicHost(host);
        } catch (URISyntaxException | IllegalArgumentException exception) {
            return false;
        }
    }

    /** Checks a hostname immediately before a network request to reduce DNS-based SSRF risk. */
    public boolean resolvesOnlyToPublicAddresses(String value) {
        if (!isValidFeedUrl(value)) return false;
        try {
            String host = new URI(value.trim()).getHost();
            if (isIpLiteral(host)) return isPublicAddress(InetAddress.getByName(host));
            InetAddress[] addresses = resolver.resolve(host);
            if (addresses.length == 0) return false;
            for (InetAddress address : addresses) {
                if (!isPublicAddress(address)) return false;
            }
            return true;
        } catch (Exception exception) {
            return false;
        }
    }

    private boolean isPublicHost(String host) {
        String normalized = host.toLowerCase(Locale.ROOT);
        if (normalized.equals("localhost") || normalized.endsWith(".localhost")
                || normalized.endsWith(".local") || normalized.endsWith(".internal")) {
            return false;
        }
        if (!isIpLiteral(normalized)) {
            return true;
        }
        String literal = normalized.startsWith("[")
                ? normalized.substring(1, normalized.length() - 1) : normalized;
        return isPublicAddress(InetAddress.ofLiteral(literal));
    }

    private boolean isPublicAddress(InetAddress address) {
        byte[] bytes = address.getAddress();
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return false;
        }
        if (bytes.length == 4) {
            int first = Byte.toUnsignedInt(bytes[0]);
            int second = Byte.toUnsignedInt(bytes[1]);
            int third = Byte.toUnsignedInt(bytes[2]);
            // loopback/site-local/link-local/multicast já saíram no teste acima
            return first != 0 && first < 240
                    && !(first == 100 && second >= 64 && second <= 127)
                    && !(first == 192 && second == 0 && (third == 0 || third == 2))
                    && !(first == 192 && second == 88 && third == 99)
                    && !(first == 198 && (second == 18 || second == 19));
        }
        boolean documentationRange = Byte.toUnsignedInt(bytes[0]) == 0x20
                && Byte.toUnsignedInt(bytes[1]) == 0x01
                && Byte.toUnsignedInt(bytes[2]) == 0x0d
                && Byte.toUnsignedInt(bytes[3]) == 0xb8;
        return (bytes[0] & 0xe0) == 0x20 && !documentationRange;
    }

    private boolean isIpLiteral(String host) {
        return host.contains(":") || host.matches("[0-9.]+");
    }
}
