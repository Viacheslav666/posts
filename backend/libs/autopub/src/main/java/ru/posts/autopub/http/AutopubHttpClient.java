package ru.posts.autopub.http;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collection;
import ru.posts.autopub.AutopubProperties;
import ru.posts.autopub.ssrf.AutopubSsrfException;
import ru.posts.autopub.ssrf.AutopubSsrfGuard;

/** HTTP GET with SSRF checks, size limits and no automatic redirects to private hosts. */
public class AutopubHttpClient {

    private final AutopubProperties properties;
    private final HttpClient httpClient;

    public AutopubHttpClient(AutopubProperties properties) {
        this.properties = properties;
        this.httpClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofMillis(Math.max(100, properties.getConnectTimeoutMs())))
                .build();
    }

    public String get(String url) {
        return get(url, properties.getAllowedHosts());
    }

    public String get(String url, Collection<String> allowedHosts) {
        URI uri = AutopubSsrfGuard.validateHttpUrl(url, allowedHosts);
        try {
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofMillis(Math.max(500, properties.getReadTimeoutMs())))
                    .header("User-Agent", "PostsAutopub/1.0")
                    .GET()
                    .build();
            HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
            int status = response.statusCode();
            if (status >= 300 && status < 400) {
                String location = response.headers().firstValue("location").orElse("");
                if (location.isBlank()) {
                    throw new AutopubHttpException("Redirect without Location");
                }
                URI next = uri.resolve(location);
                AutopubSsrfGuard.validateHttpUrl(next.toString(), allowedHosts);
                return get(next.toString(), allowedHosts);
            }
            if (status < 200 || status >= 300) {
                throw new AutopubHttpException("HTTP " + status + " for " + uri.getHost());
            }
            byte[] body = response.body() == null ? new byte[0] : response.body();
            if (body.length > properties.getMaxBytes()) {
                throw new AutopubHttpException("Response is too large");
            }
            return new String(body, StandardCharsets.UTF_8);
        } catch (AutopubSsrfException | AutopubHttpException ex) {
            throw ex;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AutopubHttpException("Request interrupted", ex);
        } catch (IOException ex) {
            throw new AutopubHttpException("Request failed: " + ex.getMessage(), ex);
        }
    }

    public String getTrusted(String url) {
        try {
            URI uri = URI.create(url);
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofMillis(Math.max(500, properties.getReadTimeoutMs())))
                    .header("User-Agent", "PostsAutopub/1.0")
                    .GET()
                    .build();
            HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new AutopubHttpException("HTTP " + response.statusCode());
            }
            byte[] body = response.body() == null ? new byte[0] : response.body();
            if (body.length > properties.getMaxBytes()) {
                throw new AutopubHttpException("Response is too large");
            }
            return new String(body, StandardCharsets.UTF_8);
        } catch (AutopubHttpException ex) {
            throw ex;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AutopubHttpException("Request interrupted", ex);
        } catch (Exception ex) {
            throw new AutopubHttpException("Request failed: " + ex.getMessage(), ex);
        }
    }
}
