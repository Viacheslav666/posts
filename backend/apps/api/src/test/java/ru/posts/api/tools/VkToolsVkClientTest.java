package ru.posts.api.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ru.posts.api.channel.ChannelProperties;

class VkToolsVkClientTest {

    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void captchaStopsWithoutRetry() throws Exception {
        AtomicInteger calls = start(14, "Captcha needed");
        VkToolsVkClient client = client();
        assertThatThrownBy(() -> client.call("token", "acc", "wall.delete", Map.of("post_id", "1")))
                .isInstanceOf(VkToolsVkException.class)
                .extracting(ex -> ((VkToolsVkException) ex).captchaNeeded())
                .isEqualTo(true);
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    void floodControlStopsWithoutRetry() throws Exception {
        AtomicInteger calls = start(9, "Flood control");
        VkToolsVkClient client = client();
        assertThatThrownBy(() -> client.call("token", "acc", "photos.delete", Map.of("photo_id", "1")))
                .isInstanceOf(VkToolsVkException.class)
                .extracting(ex -> ((VkToolsVkException) ex).floodControl())
                .isEqualTo(true);
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    void rateLimitReachedStopsWithoutRetry() throws Exception {
        AtomicInteger calls = start(29, "Rate limit reached");
        VkToolsVkClient client = client();
        assertThatThrownBy(() -> client.call("token", "acc", "video.delete", Map.of("video_id", "1")))
                .isInstanceOf(VkToolsVkException.class)
                .extracting(ex -> ((VkToolsVkException) ex).rateLimitReached())
                .isEqualTo(true);
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    void tooManyRequestsRetriesThenStops() throws Exception {
        AtomicInteger calls = start(6, "Too many requests per second");
        VkToolsProperties properties = new VkToolsProperties();
        properties.setMaxBackoffAttempts(2);
        VkToolsRateLimiter limiter = new VkToolsRateLimiter(0, 0, duration -> {});
        VkToolsVkClient client = new VkToolsVkClient(channelProperties(), limiter, properties);
        assertThatThrownBy(() -> client.call("token", "acc", "wall.delete", Map.of("post_id", "1")))
                .isInstanceOf(VkToolsVkException.class)
                .extracting(ex -> ((VkToolsVkException) ex).tooManyRequests())
                .isEqualTo(true);
        assertThat(calls.get()).isEqualTo(3);
        assertThat(limiter.extraIntervalMs("acc")).isGreaterThan(0);
    }

    private VkToolsVkClient client() {
        return new VkToolsVkClient(
                channelProperties(), new VkToolsRateLimiter(0, 0, duration -> {}), new VkToolsProperties());
    }

    private ChannelProperties channelProperties() {
        ChannelProperties properties = new ChannelProperties();
        properties.setVkApiBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        properties.setVkApiVersion("5.199");
        return properties;
    }

    private AtomicInteger start(int errorCode, String message) throws IOException {
        AtomicInteger calls = new AtomicInteger();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/method/", exchange -> {
            calls.incrementAndGet();
            byte[] body = ("{\"error\":{\"error_code\":" + errorCode + ",\"error_msg\":\"" + message + "\"}}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        return calls;
    }
}
