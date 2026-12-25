package ru.posts.autopub.ssrf;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Collection;
import java.util.Locale;
import java.util.Set;

/** Blocks private, loopback, link-local and metadata hosts for RSS/JSON fetches. */
public final class AutopubSsrfGuard {

    private AutopubSsrfGuard() {}

    public static URI validateHttpUrl(String rawUrl) {
        return validateHttpUrl(rawUrl, Set.of());
    }

    public static URI validateHttpUrl(String rawUrl, Collection<String> allowedHosts) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new AutopubSsrfException("URL is blank");
        }
        URI uri;
        try {
            uri = URI.create(rawUrl.trim());
        } catch (IllegalArgumentException ex) {
            throw new AutopubSsrfException("Malformed URL", ex);
        }
        if (uri.isOpaque()) {
            throw new AutopubSsrfException("Opaque URLs are not allowed");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new AutopubSsrfException("Only http(s) URLs are allowed");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new AutopubSsrfException("URL host is required");
        }
        String normalizedHost = host.toLowerCase(Locale.ROOT);
        if (isAllowedHost(normalizedHost, allowedHosts)) {
            return uri;
        }
        if ("localhost".equals(normalizedHost)
                || normalizedHost.endsWith(".localhost")
                || normalizedHost.endsWith(".local")
                || "metadata.google.internal".equals(normalizedHost)
                || normalizedHost.endsWith(".internal")
                || "metadata".equals(normalizedHost)) {
            throw new AutopubSsrfException("Host is not allowed: " + host);
        }
        InetAddress literal = tryParseLiteral(normalizedHost);
        if (literal != null) {
            if (isBlockedAddress(literal)) {
                throw new AutopubSsrfException("Resolved address is private/reserved: " + literal.getHostAddress());
            }
            return uri;
        }
        try {
            InetAddress[] resolved = InetAddress.getAllByName(normalizedHost);
            if (resolved.length == 0) {
                throw new AutopubSsrfException("Host did not resolve: " + host);
            }
            for (InetAddress address : resolved) {
                if (isBlockedAddress(address)) {
                    throw new AutopubSsrfException("Resolved address is private/reserved: " + address.getHostAddress());
                }
            }
        } catch (UnknownHostException ex) {
            throw new AutopubSsrfException("Host did not resolve: " + host, ex);
        }
        return uri;
    }

    static boolean isBlockedAddress(InetAddress address) {
        if (address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            int b0 = bytes[0] & 0xff;
            int b1 = bytes[1] & 0xff;
            if (b0 == 0 || b0 == 10 || b0 == 127) {
                return true;
            }
            if (b0 == 169 && b1 == 254) {
                return true;
            }
            if (b0 == 172 && b1 >= 16 && b1 <= 31) {
                return true;
            }
            if (b0 == 192 && b1 == 168) {
                return true;
            }
            if (b0 == 100 && b1 >= 64 && b1 <= 127) {
                return true;
            }
        }
        if (address instanceof Inet6Address) {
            String host = address.getHostAddress();
            if (host != null && (host.startsWith("fc") || host.startsWith("fd") || host.startsWith("fe80"))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAllowedHost(String host, Collection<String> allowedHosts) {
        if (allowedHosts == null) {
            return false;
        }
        for (String allowed : allowedHosts) {
            if (allowed != null && host.equals(allowed.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private static InetAddress tryParseLiteral(String host) {
        try {
            if (host.chars().allMatch(ch -> ch == '.' || Character.isDigit(ch)) || host.contains(":")) {
                return InetAddress.getByName(host);
            }
        } catch (UnknownHostException ignored) {
            return null;
        }
        return null;
    }
}
