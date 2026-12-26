package ru.posts.security.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class VkIdRefreshRequestTest {

    private static final String TOKEN_URI = "https://id.vk.ru/oauth2/auth";
    private static final String REDIRECT = "https://socialposts.ru/app/ws/channels/connect/vk/callback?x=1 y";

    @Test
    void legacyPutsScopeAndServiceFieldsInTheBody() {
        VkIdRefreshRequest.Prepared prepared = VkIdRefreshRequest.prepare(
                VkRefreshStrategy.LEGACY,
                TOKEN_URI,
                "54917886",
                "device 9",
                "state+1",
                "rt value",
                "groups wall photos video docs",
                REDIRECT);

        assertThat(prepared.uri().toString()).isEqualTo(TOKEN_URI);
        assertThat(prepared.body()).contains("grant_type=refresh_token");
        assertThat(prepared.body()).contains("scope=groups+wall+photos+video+docs");
        assertThat(form(prepared.body(), "device_id")).isEqualTo("device 9");
        assertThat(form(prepared.body(), "refresh_token")).isEqualTo("rt value");
        assertThat(prepared.sentScope()).isEqualTo("groups wall photos video docs");
        assertThat(prepared.uri().toString()).doesNotContain("redirect_uri");
    }

    @Test
    void noScopeOmitsScopeFromTheBody() {
        VkIdRefreshRequest.Prepared prepared = VkIdRefreshRequest.prepare(
                VkRefreshStrategy.NO_SCOPE,
                TOKEN_URI,
                "54917886",
                "device-9",
                "state-1",
                "old-rt",
                "groups wall",
                REDIRECT);

        assertThat(prepared.uri().toString()).isEqualTo(TOKEN_URI);
        assertThat(prepared.body()).doesNotContain("scope=");
        assertThat(prepared.body()).contains("refresh_token=old-rt");
        assertThat(prepared.sentScope()).isNull();
    }

    @Test
    void sdkCompatiblePutsServiceFieldsInTheQueryAndRefreshTokenInTheBody() {
        VkIdRefreshRequest.Prepared prepared = VkIdRefreshRequest.prepare(
                VkRefreshStrategy.SDK_COMPATIBLE,
                TOKEN_URI,
                "54917886",
                "device 9",
                "state+1",
                "rt value",
                "groups wall",
                REDIRECT);

        String uri = prepared.uri().toString();
        assertThat(uri).startsWith(TOKEN_URI + "?grant_type=refresh_token");
        assertThat(uri).contains("client_id=54917886");
        assertThat(uri).contains("device_id=device+9");
        assertThat(uri).contains("redirect_uri=" + VkIdRefreshRequest.enc(REDIRECT));
        assertThat(uri).contains("state=state%2B1");
        assertThat(uri).contains("scope=groups+wall");
        assertThat(uri).doesNotContain("refresh_token=");
        assertThat(prepared.body()).isEqualTo("refresh_token=rt+value");
        assertThat(prepared.body()).doesNotContain("scope=");
        assertThat(prepared.sentScope()).isEqualTo("groups wall");
        assertThat(query(uri, "redirect_uri")).isEqualTo(REDIRECT);
        assertThat(query(uri, "scope")).isEqualTo("groups wall");
    }

    @Test
    void sdkCompatibleOmitsScopeWhenNoneWasRequested() {
        VkIdRefreshRequest.Prepared prepared = VkIdRefreshRequest.prepare(
                VkRefreshStrategy.SDK_COMPATIBLE,
                TOKEN_URI,
                "54917886",
                "device-9",
                "state-1",
                "old-rt",
                null,
                REDIRECT);

        assertThat(prepared.uri().toString()).doesNotContain("scope=");
        assertThat(prepared.sentScope()).isNull();
    }

    @Test
    void sdkCompatibleRequiresRedirectUri() {
        assertThatThrownBy(() -> VkIdRefreshRequest.prepare(
                        VkRefreshStrategy.SDK_COMPATIBLE, TOKEN_URI, "1", "d", "s", "rt", null, " "))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("redirect_uri");
    }

    @Test
    void storedRedirectUriWinsOverTheConfiguredFallback() {
        assertThat(VkIdRefreshRequest.resolveRedirectUri(" https://stored/cb ", "https://fallback/cb"))
                .isEqualTo("https://stored/cb");
        assertThat(VkIdRefreshRequest.resolveRedirectUri(" ", "https://fallback/cb"))
                .isEqualTo("https://fallback/cb");
        assertThat(VkIdRefreshRequest.resolveRedirectUri(null, null)).isNull();
    }

    private static String form(String body, String name) {
        return field(body, name);
    }

    private static String query(String uri, String name) {
        int q = uri.indexOf('?');
        return field(q < 0 ? "" : uri.substring(q + 1), name);
    }

    private static String field(String encoded, String name) {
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
