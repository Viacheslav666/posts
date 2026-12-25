package ru.posts.api.communitymessages;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ru.posts.api.channel.ChannelProperties;
import ru.posts.api.error.ApiException;
import ru.posts.social.api.ApiCallThrottle;

class VkCommunityMessagesClientTest {

    private HttpServer server;
    private String baseUrl;
    private final AtomicInteger hits = new AtomicInteger();
    private final List<Long> sleeps = new ArrayList<>();
    private volatile String nextBody = "{\"response\":{\"ok\":true}}";

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/method/messages.getConversations", exchange -> {
            hits.incrementAndGet();
            byte[] bytes = nextBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void retriesOnError6ThenSucceeds() {
        AtomicInteger attempt = new AtomicInteger();
        nextBody = "{\"error\":{\"error_code\":6,\"error_msg\":\"Too many requests per second\"}}";
        server.removeContext("/method/messages.getConversations");
        server.createContext("/method/messages.getConversations", exchange -> {
            int n = attempt.incrementAndGet();
            String body = n == 1
                    ? "{\"error\":{\"error_code\":6,\"error_msg\":\"Too many requests per second\"}}"
                    : "{\"response\":{\"count\":0,\"items\":[]}}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });

        JsonNode response = client().call("token", "messages.getConversations", Map.of("count", "1"), "key");
        assertThat(response.path("count").asInt()).isEqualTo(0);
        assertThat(attempt.get()).isEqualTo(2);
        assertThat(sleeps).containsExactly(300L);
    }

    @Test
    void retriesOnError14ThenFailsAfterBudget() {
        nextBody = "{\"error\":{\"error_code\":14,\"error_msg\":\"Captcha needed\"}}";
        assertThatThrownBy(() -> client().call("token", "messages.getConversations", Map.of(), "key"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("частоту");
        assertThat(hits.get()).isEqualTo(4);
        assertThat(sleeps).containsExactly(300L, 600L, 1200L);
    }

    private VkCommunityMessagesClient client() {
        ChannelProperties properties = new ChannelProperties();
        properties.setSocialBaseUrl(baseUrl);
        properties.setVkApiBaseUrl(baseUrl);
        return new VkCommunityMessagesClient(properties, ApiCallThrottle.NONE, sleeps::add);
    }
}
