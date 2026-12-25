package ru.posts.cover.ssrf;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;

/**
 * SSRF guard for cover widget fetches (JSON, RSS, images, weather geocoding). Blocks private,
 * loopback, link-local and metadata addresses. Re-check on redirects.
 */
public final class CoverSsrfGuard {

    public static final int MAX_BYTES = 2 * 1024 * 1024;
    public static final int MAX_REDIRECTS = 5;

    private CoverSsrfGuard() {}

    public static URI validateHttpUrl(String rawUrl) {
        return validateHttpUrl(rawUrl, HostResolver.SYSTEM);
    }

    public static URI validateHttpUrl(String rawUrl, HostResolver resolver) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new CoverSsrfBlockedException("URL is blank");
        }
        URI uri;
        try {
            uri = URI.create(rawUrl.trim());
        } catch (IllegalArgumentException ex) {
            throw new CoverSsrfBlockedException("Malformed URL", ex);
        }
        return validateUri(uri, resolver);
    }

    public static URI validateUri(URI uri, HostResolver resolver) {
        if (uri == null || uri.isOpaque()) {
            throw new CoverSsrfBlockedException("Opaque URLs are not allowed");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new CoverSsrfBlockedException("Only http(s) URLs are allowed");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new CoverSsrfBlockedException("URL host is required");
        }
        String normalizedHost = host.toLowerCase(Locale.ROOT);
        if ("localhost".equals(normalizedHost)
                || normalizedHost.endsWith(".localhost")
                || normalizedHost.endsWith(".local")
                || "metadata.google.internal".equals(normalizedHost)
                || normalizedHost.endsWith(".internal")
                || "metadata".equals(normalizedHost)) {
            throw new CoverSsrfBlockedException("Host is not allowed: " + host);
        }
        InetAddress literal = tryParseLiteral(normalizedHost);
        if (literal != null) {
            if (isBlockedAddress(literal)) {
                throw new CoverSsrfBlockedException(
                        "Resolved address is private/reserved: " + literal.getHostAddress());
            }
            return uri;
        }
        InetAddress[] addresses;
        try {
            addresses = resolver.resolve(host);
        } catch (UnknownHostException ex) {
            throw new CoverSsrfBlockedException("Cannot resolve host: " + host, ex);
        }
        if (addresses == null || addresses.length == 0) {
            throw new CoverSsrfBlockedException("Cannot resolve host: " + host);
        }
        for (InetAddress address : addresses) {
            if (isBlockedAddress(address)) {
                throw new CoverSsrfBlockedException(
                        "Resolved address is private/reserved: " + address.getHostAddress());
            }
        }
        return uri;
    }

    public static boolean isBlockedAddress(InetAddress address) {
        if (address == null) {
            return true;
        }
        InetAddress unwrapped = unwrapMapped(address);
        return unwrapped.isAnyLocalAddress()
                || unwrapped.isLoopbackAddress()
                || unwrapped.isLinkLocalAddress()
                || unwrapped.isSiteLocalAddress()
                || unwrapped.isMulticastAddress()
                || isUniqueLocal(unwrapped)
                || isCarrierGradeNat(unwrapped)
                || isReserved(unwrapped);
    }

    private static InetAddress unwrapMapped(InetAddress address) {
        if (address instanceof Inet6Address) {
            byte[] bytes = address.getAddress();
            boolean mapped = true;
            for (int i = 0; i < 10; i++) {
                if (bytes[i] != 0) {
                    mapped = false;
                    break;
                }
            }
            if (mapped && (bytes[10] & 0xff) == 0xff && (bytes[11] & 0xff) == 0xff) {
                try {
                    return InetAddress.getByAddress(new byte[] {bytes[12], bytes[13], bytes[14], bytes[15]});
                } catch (UnknownHostException ignored) {
                    return address;
                }
            }
        }
        return address;
    }

    private static boolean isUniqueLocal(InetAddress address) {
        byte[] bytes = address.getAddress();
        return bytes.length == 16 && (bytes[0] & 0xfe) == 0xfc;
    }

    private static boolean isCarrierGradeNat(InetAddress address) {
        byte[] bytes = address.getAddress();
        if (bytes.length != 4) {
            return false;
        }
        int b0 = bytes[0] & 0xff;
        int b1 = bytes[1] & 0xff;
        return b0 == 100 && b1 >= 64 && b1 <= 127;
    }

    private static boolean isReserved(InetAddress address) {
        byte[] bytes = address.getAddress();
        if (bytes.length != 4) {
            return false;
        }
        int b0 = bytes[0] & 0xff;
        int b1 = bytes[1] & 0xff;
        if (b0 == 0 || b0 >= 240) {
            return true;
        }
        if (b0 == 192 && b1 == 0) {
            return true;
        }
        if (b0 == 198 && (b1 == 18 || b1 == 19 || b1 == 51)) {
            return true;
        }
        if (b0 == 203 && b1 == 0) {
            return true;
        }
        return b0 == 169 && b1 == 254;
    }

    private static InetAddress tryParseLiteral(String host) {
        String h = host;
        if (h.startsWith("[") && h.endsWith("]")) {
            h = h.substring(1, h.length() - 1);
        }
        try {
            if (h.indexOf(':') >= 0) {
                return InetAddress.getByName(h);
            }
            if (h.chars().filter(ch -> ch == '.').count() == 3
                    && h.chars().allMatch(ch -> ch == '.' || (ch >= '0' && ch <= '9'))) {
                return InetAddress.getByName(h);
            }
        } catch (Exception ignored) {
            return null;
        }
        return null;
    }

    @FunctionalInterface
    public interface HostResolver {
        HostResolver SYSTEM = InetAddress::getAllByName;

        InetAddress[] resolve(String host) throws UnknownHostException;
    }
}
