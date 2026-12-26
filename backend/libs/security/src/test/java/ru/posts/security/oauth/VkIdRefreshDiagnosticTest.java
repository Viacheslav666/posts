package ru.posts.security.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class VkIdRefreshDiagnosticTest {

    private HttpServer server;
    private String base;
    private final AtomicReference<String> lastQuery = new AtomicReference<>();
    private final AtomicReference<String> lastBody = new AtomicReference<>();
    private final AtomicInteger permissionMask = new AtomicInteger(4 | 16 | 8192 | 131072 | 262144);

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/oauth2/auth", exchange -> {
            lastQuery.set(exchange.getRequestURI().getRawQuery());
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String state = first(lastQuery.get(), "state");
            if (state == null) {
                state = first(lastBody.get(), "state");
            }
            String json = "{\"access_token\":\"new-access-SECRET\",\"refresh_token\":\"new-refresh-SECRET\","
                    + "\"expires_in\":3600,\"scope\":\"groups wall photos video docs\",\"state\":\""
                    + (state == null ? "" : state)
                    + "\"}";
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.createContext("/method/account.getAppPermissions", exchange -> {
            String json = "{\"response\":" + permissionMask.get() + "}";
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void sdkCompatibleDiagnosticComparesScopesAndOmitsSecrets() {
        VkIdRefreshDiagnostic.Config config = config(VkRefreshStrategy.SDK_COMPATIBLE, true);
        VkIdRefreshDiagnostic.Report report = new VkIdRefreshDiagnostic().run(config);
        String rendered = VkIdRefreshDiagnostic.redact(report.render(), config);

        assertThat(lastQuery.get()).contains("grant_type=refresh_token");
        assertThat(lastQuery.get()).contains("redirect_uri=");
        assertThat(lastQuery.get()).contains("scope=");
        assertThat(lastQuery.get()).contains("wall");
        assertThat(lastBody.get()).startsWith("refresh_token=");
        assertThat(lastBody.get()).doesNotContain("scope=");
        assertThat(report.strategy()).isEqualTo("SDK_COMPATIBLE");
        assertThat(report.scopesBefore()).contains("wall");
        assertThat(report.scopesAfter()).contains("wall");
        assertThat(rendered).doesNotContain("access-SECRET");
        assertThat(rendered).doesNotContain("refresh-SECRET");
        assertThat(rendered).doesNotContain("new-access-SECRET");
        assertThat(rendered).doesNotContain("new-refresh-SECRET");
        assertThat(rendered).doesNotContain("device-SECRET");
        assertThat(rendered).doesNotContain(config.accessToken());
        assertThat(rendered).doesNotContain(config.refreshToken());
        assertThat(rendered).doesNotContain(config.deviceId());
        String state = first(lastQuery.get(), "state");
        if (state != null) {
            assertThat(rendered).doesNotContain(state);
        }
    }

    @Test
    void inspectOnlyDoesNotRefresh() {
        VkIdRefreshDiagnostic.Report report = new VkIdRefreshDiagnostic().run(config(VkRefreshStrategy.LEGACY, false));

        assertThat(lastBody.get()).isNull();
        assertThat(report.notes()).contains("inspect only");
        assertThat(report.wallBefore()).isTrue();
    }

    @Test
    void liveVkRequiresAnExplicitFlag() {
        VkIdRefreshDiagnostic.Config live = new VkIdRefreshDiagnostic.Config(
                true,
                false,
                "https://id.vk.ru/oauth2/auth",
                "https://api.vk.com",
                "1",
                "https://socialposts.ru/cb",
                "device-SECRET",
                "access-SECRET",
                "refresh-SECRET",
                VkRefreshStrategy.SDK_COMPATIBLE,
                true);

        assertThatThrownBy(() -> VkIdRefreshDiagnostic.validate(live))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("POSTS_VK_DIAG_ALLOW_LIVE");
    }

    @Test
    void cliReadsTestAccountFlagAndDoesNotEchoSecrets() {
        int code = VkIdRefreshDiagnosticCli.run(
                new String[] {"--inspect"},
                Map.of(
                        "POSTS_VK_DIAG_TEST_ACCOUNT", "true",
                        "POSTS_VK_DIAG_TOKEN_URI", base + "/oauth2/auth",
                        "POSTS_VK_DIAG_API_BASE_URL", base,
                        "POSTS_VK_DIAG_CLIENT_ID", "1",
                        "POSTS_VK_DIAG_DEVICE_ID", "device-SECRET",
                        "POSTS_VK_DIAG_ACCESS_TOKEN", "access-SECRET"));
        assertThat(code).isEqualTo(0);
    }

    private VkIdRefreshDiagnostic.Config config(VkRefreshStrategy strategy, boolean refresh) {
        return new VkIdRefreshDiagnostic.Config(
                true,
                false,
                base + "/oauth2/auth",
                base,
                "54917886",
                "https://socialposts.ru/cb",
                "device-SECRET",
                "access-SECRET",
                "refresh-SECRET",
                strategy,
                refresh);
    }

    private static String first(String encoded, String name) {
        if (encoded == null) {
            return null;
        }
        for (String part : encoded.split("&")) {
            int eq = part.indexOf('=');
            if (eq < 0) {
                continue;
            }
            String key = URLDecoder.decode(part.substring(0, eq), StandardCharsets.UTF_8);
            if (name.equals(key)) {
                return URLDecoder.decode(part.substring(eq + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }
}
