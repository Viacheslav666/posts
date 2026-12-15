package ru.posts.api.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import ru.posts.api.error.ApiException;
import ru.posts.social.api.ApiCallThrottle;
import ru.posts.social.api.ErrorClass;
import ru.posts.social.api.SocialApiException;

class SocialConnectClientTest {

    private static final String VK_ID_TOKEN = "https://id.vk.ru/oauth2/auth";
    private static final String VK_API = "https://api.vk.com";

    private ChannelProperties properties;
    private MockRestServiceServer socialServer;
    private MockRestServiceServer vkApiServer;
    private SocialConnectClient client;

    @BeforeEach
    void setUp() {
        properties = new ChannelProperties();
        properties.setSocialBaseUrl("http://emulator:8090");
        properties.setVkAuthorizationUri("https://id.vk.ru/authorize");
        properties.setVkTokenUri(VK_ID_TOKEN);
        properties.setVkClientId("54917886");
        properties.setVkApiBaseUrl(VK_API);

        RestClient.Builder socialBuilder = RestClient.builder().baseUrl("http://emulator:8090");
        socialServer = MockRestServiceServer.bindTo(socialBuilder).build();

        RestClient.Builder vkBuilder = RestClient.builder().baseUrl(VK_API);
        vkApiServer = MockRestServiceServer.bindTo(vkBuilder).build();

        client = new SocialConnectClientForTest(properties, socialBuilder.build(), vkBuilder.build());
    }

    @Test
    void vkIdExchangeOmitsClientSecretAndSendsDeviceId() {
        socialServer
                .expect(requestTo(VK_ID_TOKEN))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(request -> {
                    String body = request.getBody().toString();
                    assertThat(body).contains("device_id=device-1");
                    assertThat(body).contains("code_verifier=verifier");
                    assertThat(body).doesNotContain("client_secret");
                })
                .andRespond(withSuccess(
                        """
                        {"access_token":"at","refresh_token":"rt","expires_in":3600,"user_id":"42","state":"st"}
                        """,
                        MediaType.APPLICATION_JSON));

        vkApiServer
                .expect(requestTo(VK_API + "/method/users.get"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(
                        """
                        {"response":[{"id":42,"first_name":"Ivan","last_name":"P"}]}
                        """,
                        MediaType.APPLICATION_JSON));

        SocialConnectClient.OAuthToken token = client.exchangeVk(
                "code", "verifier", "https://socialposts.ru/channels/connect/vk/callback", "device-1", "st");

        socialServer.verify();
        assertThat(token.accessToken()).isEqualTo("at");
        assertThat(token.externalUserId()).isEqualTo("42");
        assertThat(token.displayName()).isEqualTo("Ivan P");
        assertThat(token.scopes()).isNull();
    }

    @Test
    void vkTokenResponseScopesAreParsed() {
        assertThat(SocialConnectClient.parseScopes(new com.fasterxml.jackson.databind.ObjectMapper()
                        .valueToTree(java.util.Map.of("scope", "wall groups email"))))
                .containsExactly("wall", "groups", "email");
        assertThat(SocialConnectClient.parseScopes(new com.fasterxml.jackson.databind.ObjectMapper()
                        .valueToTree(java.util.Map.of("access_token", "at"))))
                .isNull();
    }

    @Test
    void vkIdRefreshRotatesTokens() {
        socialServer
                .expect(requestTo(VK_ID_TOKEN))
                .andExpect(method(HttpMethod.POST))
                .andExpect(request -> {
                    String body = request.getBody().toString();
                    assertThat(body).contains("grant_type=refresh_token");
                    assertThat(body).contains("state=state-32-chars-aaaaaaaaaaaa");
                    assertThat(body).contains("device_id=device-1");
                    assertThat(body).doesNotContain("client_secret");
                })
                .andRespond(withSuccess(
                        """
                        {"access_token":"new-at","refresh_token":"new-rt","expires_in":3600,"user_id":"42","state":"state-32-chars-aaaaaaaaaaaa"}
                        """,
                        MediaType.APPLICATION_JSON));

        SocialConnectClient.OAuthToken token = client.refreshVk("old-rt", "device-1", "state-32-chars-aaaaaaaaaaaa");
        assertThat(token.accessToken()).isEqualTo("new-at");
        assertThat(token.refreshToken()).isEqualTo("new-rt");
        assertThat(token.scopes()).isNull();
    }

    @Test
    void authorizeUrlSendsTheConfiguredScopes() {
        String url = client.buildVkAuthorizeUrl("state-1", "challenge", "https://socialposts.ru/cb");

        assertThat(url).contains("scope=groups+wall");
        assertThat(url).contains("client_id=54917886");
        assertThat(url).doesNotContain("client_secret");
    }

    @Test
    void codeExchangeKeepsReturnedScopesAndLeavesOmittedScopesUnconfirmed() {
        socialServer
                .expect(requestTo(VK_ID_TOKEN))
                .andRespond(withSuccess(
                        """
                        {"access_token":"at","refresh_token":"rt","expires_in":3600,"user_id":"42","scope":"wall groups","state":"st"}
                        """,
                        MediaType.APPLICATION_JSON));
        vkApiServer
                .expect(requestTo(VK_API + "/method/users.get"))
                .andRespond(withSuccess(
                        "{\"response\":[{\"id\":42,\"first_name\":\"Ivan\",\"last_name\":\"P\"}]}",
                        MediaType.APPLICATION_JSON));

        SocialConnectClient.OAuthToken granted = client.exchangeVk(
                "code", "verifier", "https://socialposts.ru/channels/connect/vk/callback", "device-1", "st");
        assertThat(granted.scopes()).containsExactly("wall", "groups");

        socialServer.reset();
        vkApiServer.reset();
        socialServer
                .expect(requestTo(VK_ID_TOKEN))
                .andRespond(withSuccess(
                        """
                        {"access_token":"at2","refresh_token":"rt2","expires_in":3600,"user_id":"42","state":"st"}
                        """,
                        MediaType.APPLICATION_JSON));
        vkApiServer
                .expect(requestTo(VK_API + "/method/users.get"))
                .andRespond(withSuccess(
                        "{\"response\":[{\"id\":42,\"first_name\":\"Ivan\",\"last_name\":\"P\"}]}",
                        MediaType.APPLICATION_JSON));

        SocialConnectClient.OAuthToken omitted = client.exchangeVk(
                "code", "verifier", "https://socialposts.ru/channels/connect/vk/callback", "device-1", "st");
        assertThat(omitted.scopes()).isNull();
        assertThat(omitted.accessToken()).isEqualTo("at2");
    }

    @Test
    void http200And403WithBodyAnd403WithoutBodyStayDistinct() {
        socialServer
                .expect(requestTo(VK_ID_TOKEN))
                .andRespond(withSuccess(
                        """
                        {"access_token":"at","refresh_token":"rt","expires_in":3600,"user_id":"42","state":"state-32-chars-aaaaaaaaaaaa"}
                        """,
                        MediaType.APPLICATION_JSON));
        SocialConnectClient.OAuthToken token = client.refreshVk("old-rt", "device-1", "state-32-chars-aaaaaaaaaaaa");
        assertThat(token.accessToken()).isEqualTo("at");

        socialServer.reset();
        socialServer
                .expect(requestTo(VK_ID_TOKEN))
                .andRespond(
                        withStatus(HttpStatus.FORBIDDEN)
                                .contentType(MediaType.APPLICATION_JSON)
                                .body(
                                        "{\"error\":\"invalid_grant\",\"error_description\":\"LEAKED_REFRESH_PLAIN vk2.a.LEAKEDACCESS\"}"));
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> client.refreshVk("old-rt", "device-1", "state-32-chars-aaaaaaaaaaaa"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("OAuth token exchange rejected for vk")
                .hasMessageNotContaining("LEAKED_REFRESH_PLAIN")
                .hasMessageNotContaining("vk2.a.LEAKEDACCESS")
                .hasMessageNotContaining("old-rt");

        socialServer.reset();
        socialServer.expect(requestTo(VK_ID_TOKEN)).andRespond(withStatus(HttpStatus.FORBIDDEN));
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> client.refreshVk("old-rt", "device-1", "state-32-chars-aaaaaaaaaaaa"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("OAuth token exchange failed for vk without a provider error");
    }

    @Test
    void oauthErrorsDoNotLogTokensOrKek() {
        Logger logger = (Logger) LoggerFactory.getLogger(SocialConnectClient.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.DEBUG);
        try {
            socialServer
                    .expect(requestTo(VK_ID_TOKEN))
                    .andRespond(
                            withStatus(HttpStatus.FORBIDDEN)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .body(
                                            "{\"error\":\"invalid_grant\",\"refresh_token\":\"old-rt\",\"kek\":\"vk-refresh-test\","
                                                    + "\"access_token\":\"vk2.a.LEAKEDACCESS\",\"error_description\":\"LEAKED_REFRESH_PLAIN\"}"));

            org.assertj.core.api.Assertions.assertThatThrownBy(
                            () -> client.refreshVk("old-rt", "device-1", "state-32-chars-aaaaaaaaaaaa"))
                    .isInstanceOf(IllegalStateException.class);

            String logs = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .reduce("", (left, right) -> left + "\n" + right);
            assertThat(logs).contains("rejected");
            assertThat(logs).doesNotContain("LEAKED_REFRESH_PLAIN");
            assertThat(logs).doesNotContain("vk2.a.LEAKEDACCESS");
            assertThat(logs).doesNotContain("old-rt");
            assertThat(logs).doesNotContain("vk-refresh-test");
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void vkIdRefreshRejectsEchoedStateMismatch() {
        socialServer
                .expect(requestTo(VK_ID_TOKEN))
                .andRespond(withSuccess(
                        "{\"access_token\":\"new-at\",\"refresh_token\":\"new-rt\",\"expires_in\":3600,\"state\":\"other\"}",
                        MediaType.APPLICATION_JSON));

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> client.refreshVk("old-rt", "device-1", "state-32-chars-aaaaaaaaaaaa"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void probeProfileUsesUsersGet() {
        vkApiServer
                .expect(requestTo(VK_API + "/method/users.get"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(request -> assertThat(request.getBody().toString()).contains("user_ids=1001"))
                .andRespond(withSuccess("{\"response\":[{\"id\":1001}]}", MediaType.APPLICATION_JSON));

        assertThat(client.probeToken("vk", "user-token", "1001")).isTrue();
        vkApiServer.verify();
    }

    @Test
    void parseRealVkGroupsResponse() {
        vkApiServer
                .expect(requestTo(VK_API + "/method/groups.get"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(
                        """
                        {"response":{"count":1,"items":[{"id":1,"name":"G","screen_name":"g",
                        "photo_100":"https://p","type":"group","is_admin":1,"admin_level":3}]}}
                        """,
                        MediaType.APPLICATION_JSON));

        vkApiServer
                .expect(requestTo(VK_API + "/method/users.get"))
                .andRespond(withSuccess(
                        "{\"response\":[{\"id\":9,\"first_name\":\"A\",\"last_name\":\"B\"}]}",
                        MediaType.APPLICATION_JSON));
        vkApiServer
                .expect(requestTo(VK_API + "/method/users.get"))
                .andRespond(withSuccess("{\"response\":[{\"id\":9}]}", MediaType.APPLICATION_JSON));

        List<SocialConnectClient.RemoteChannel> targets = client.listVkAdminTargets("user-token", "vk-user:9");
        assertThat(targets).hasSize(2);
        assertThat(targets.get(0).groupToken()).isNull();
        assertThat(targets.get(0).title()).isEqualTo("G");
        assertThat(targets.get(1).type()).isEqualTo("profile");
    }

    @Test
    void emulatorExchangeStillUsesClientSecret() {
        ChannelProperties emulatorProps = new ChannelProperties();
        emulatorProps.setSocialBaseUrl("http://emulator:8090");
        emulatorProps.setVkTokenUri("http://emulator:8090/oauth/vk/token");
        emulatorProps.setVkAuthorizationUri("http://emulator:8090/oauth/vk/authorize");
        RestClient.Builder socialBuilder = RestClient.builder().baseUrl("http://emulator:8090");
        MockRestServiceServer emulatorServer =
                MockRestServiceServer.bindTo(socialBuilder).build();
        SocialConnectClient emulatorClient =
                new SocialConnectClientForTest(emulatorProps, socialBuilder.build(), socialBuilder.build());

        emulatorServer
                .expect(requestTo("http://emulator:8090/oauth/vk/token"))
                .andExpect(request -> assertThat(request.getBody().toString()).contains("client_secret"))
                .andRespond(withSuccess(
                        """
                        {"access_token":"at","refresh_token":"rt","expires_in":3600,"user_id":"1","name":"N"}
                        """,
                        MediaType.APPLICATION_JSON));

        SocialConnectClient.OAuthToken token = emulatorClient.exchangeVk("c", "v", "http://app/cb", null, null);
        assertThat(token.accessToken()).isEqualTo("at");
        emulatorServer.verify();
    }

    @Test
    void vkMethodCallsUseTheAccountKeyAndTokenRefreshDoesNot() {
        List<String> seen = new ArrayList<>();
        ApiCallThrottle throttle = (ctx, method) -> {
            String key = ctx.socialAccountId() != null ? ctx.socialAccountId().toString() : ctx.externalId();
            seen.add(method + ":" + key);
        };
        RestClient.Builder socialBuilder = RestClient.builder().baseUrl("http://emulator:8090");
        MockRestServiceServer social =
                MockRestServiceServer.bindTo(socialBuilder).build();
        RestClient.Builder vkBuilder = RestClient.builder().baseUrl(VK_API);
        MockRestServiceServer vk = MockRestServiceServer.bindTo(vkBuilder).build();
        SocialConnectClient throttled =
                new SocialConnectClientForTest(properties, socialBuilder.build(), vkBuilder.build(), throttle);

        social.expect(requestTo(VK_ID_TOKEN))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(
                        """
                        {"access_token":"new-at","refresh_token":"new-rt","expires_in":3600,"user_id":"42","state":"state-32-chars-aaaaaaaaaaaa"}
                        """,
                        MediaType.APPLICATION_JSON));
        throttled.refreshVk("old-rt", "device-1", "state-32-chars-aaaaaaaaaaaa");
        assertThat(seen).isEmpty();

        vk.expect(requestTo(VK_API + "/method/groups.get"))
                .andRespond(withSuccess("{\"response\":{\"count\":0,\"items\":[]}}", MediaType.APPLICATION_JSON));
        vk.expect(requestTo(VK_API + "/method/users.get"))
                .andRespond(
                        withSuccess("{\"error\":{\"error_code\":5,\"error_msg\":\"no\"}}", MediaType.APPLICATION_JSON));
        throttled.listVkAdminTargets("user-token", "vk-user:42");
        assertThat(seen).containsExactly("groups.get:vk-user:42", "users.get:vk-user:42");

        vk.reset();
        seen.clear();
        UUID accountId = UUID.fromString("019a0000-0000-7000-8000-0000000000aa");
        vk.expect(requestTo(VK_API + "/method/groups.getById"))
                .andRespond(withSuccess("{\"response\":[{\"id\":1}]}", MediaType.APPLICATION_JSON));
        assertThat(throttled
                        .callVk(
                                "groups.getById",
                                java.util.Map.of("access_token", "t", "group_id", "1"),
                                accountId.toString())
                        .ok())
                .isTrue();
        assertThat(seen).containsExactly("groups.getById:" + accountId);

        ApiCallThrottle deny = (ctx, method) -> {
            throw new SocialApiException(
                    ErrorClass.RATE_LIMITED,
                    "VK rate limit",
                    429,
                    java.time.Duration.ofSeconds(1),
                    null,
                    "6",
                    method,
                    null,
                    "rate_limited");
        };
        SocialConnectClient denied =
                new SocialConnectClientForTest(properties, socialBuilder.build(), vkBuilder.build(), deny);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> denied.callVk("users.get", java.util.Map.of("access_token", "t"), "vk-user:42"))
                .isInstanceOf(ApiException.class);
    }

    static final class SocialConnectClientForTest extends SocialConnectClient {
        SocialConnectClientForTest(ChannelProperties properties, RestClient social, RestClient vkApi) {
            this(properties, social, vkApi, ApiCallThrottle.NONE);
        }

        SocialConnectClientForTest(
                ChannelProperties properties, RestClient social, RestClient vkApi, ApiCallThrottle throttle) {
            super(properties, throttle);
            inject(social, vkApi);
        }

        private void inject(RestClient social, RestClient vkApi) {
            try {
                var socialField = SocialConnectClient.class.getDeclaredField("socialClient");
                socialField.setAccessible(true);
                socialField.set(this, social);
                var vkField = SocialConnectClient.class.getDeclaredField("vkApiClient");
                vkField.setAccessible(true);
                vkField.set(this, vkApi);
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException(ex);
            }
        }
    }
}
