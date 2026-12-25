package ru.posts.cover.ssrf;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/** HTTP GET with SSRF checks, redirect re-validation and a body size cap. */
public class CoverSafeFetcher {

    private final HttpClient httpClient;
    private final CoverSsrfGuard.HostResolver resolver;
    private final boolean allowLoopbackForTests;

    public CoverSafeFetcher() {
        this(CoverSsrfGuard.HostResolver.SYSTEM, false);
    }

    public CoverSafeFetcher(CoverSsrfGuard.HostResolver resolver, boolean allowLoopbackForTests) {
        this.resolver = resolver == null ? CoverSsrfGuard.HostResolver.SYSTEM : resolver;
        this.allowLoopbackForTests = allowLoopbackForTests;
        this.httpClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    public byte[] fetchBytes(String rawUrl) {
        return fetch(rawUrl).body();
    }

    public String fetchText(String rawUrl) {
        return new String(fetch(rawUrl).body(), StandardCharsets.UTF_8);
    }

    public FetchResult fetch(String rawUrl) {
        URI current = validate(rawUrl);
        int redirects = 0;
        while (true) {
            HttpRequest request = HttpRequest.newBuilder(current)
                    .timeout(Duration.ofSeconds(10))
                    .header("User-Agent", "PostsCoverBuilder/1.0")
                    .header("Accept", "*/*")
                    .GET()
                    .build();
            HttpResponse<InputStream> response;
            try {
                response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
            } catch (IOException | InterruptedException ex) {
                if (ex instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                throw new CoverSsrfBlockedException("Fetch failed: " + ex.getMessage(), ex);
            }
            int status = response.statusCode();
            if (status >= 300 && status < 400) {
                String location = response.headers().firstValue("location").orElse(null);
                closeQuietly(response.body());
                if (location == null || location.isBlank()) {
                    throw new CoverSsrfBlockedException("Redirect without Location");
                }
                redirects++;
                if (redirects > CoverSsrfGuard.MAX_REDIRECTS) {
                    throw new CoverSsrfBlockedException("Too many redirects");
                }
                current = validate(current.resolve(location).toString());
                continue;
            }
            if (status < 200 || status >= 300) {
                closeQuietly(response.body());
                throw new CoverSsrfBlockedException("HTTP " + status + " for " + current);
            }
            try (InputStream in = response.body()) {
                return new FetchResult(
                        readLimited(in),
                        response.headers().firstValue("content-type").orElse(""));
            } catch (IOException ex) {
                throw new CoverSsrfBlockedException("Failed to read body", ex);
            }
        }
    }

    private URI validate(String rawUrl) {
        if (allowLoopbackForTests) {
            URI uri = URI.create(rawUrl.trim());
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(java.util.Locale.ROOT);
            if (!"http".equals(scheme) && !"https".equals(scheme)) {
                throw new CoverSsrfBlockedException("Only http(s) URLs are allowed");
            }
            return uri;
        }
        return CoverSsrfGuard.validateHttpUrl(rawUrl, resolver);
    }

    private static byte[] readLimited(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int total = 0;
        int n;
        while ((n = in.read(buf)) >= 0) {
            total += n;
            if (total > CoverSsrfGuard.MAX_BYTES) {
                throw new CoverSsrfBlockedException("Response exceeds size limit");
            }
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static void closeQuietly(InputStream in) {
        if (in == null) {
            return;
        }
        try {
            in.close();
        } catch (IOException ignored) {
            // ignore
        }
    }

    public record FetchResult(byte[] body, String contentType) {}
}
