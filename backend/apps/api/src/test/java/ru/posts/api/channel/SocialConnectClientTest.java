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
    void authorizeUrlRequestsPublishingMediaAndConsentByDefaultInVkIdMode() {
        String url = client.buildVkAuthorizeUrl("state-1", "challenge", "https://socialposts.ru/cb");

        assertThat(url).containsOnlyOnce("&scope=").contains("&scope=groups+wall+photos+video+docs&");
        assertThat(url).doesNotContain("friends");
        assertThat(url).doesNotContain("offline");
        assertThat(url).contains("client_id=54917886");
        assertThat(url).contains("state=state-1");
        assertThat(url).contains("code_challenge=challenge");
        assertThat(url).contains("code_challenge_method=S256");
        assertThat(url).contains("prompt=consent");
        assertThat(url).doesNotContain("client_secret");
    }

    @Test
    void authorizeUrlRespectsExplicitLimitedGrantOnReconnect() {
        properties.setVkScopes("groups wall offline");
        String url = client.buildVkAuthorizeUrl("state-2", "challenge", "https://socialposts.ru/cb");

        assertThat(url).containsOnlyOnce("&scope=").contains("&scope=groups+wall&prompt=consent");
        assertThat(url).doesNotContain("offline", "photos", "video", "docs");
    }

    @Test
    void authorizeUrlOmitsConsentOutsideVkIdMode() {
        ChannelProperties emulatorProps = new ChannelProperties();
        emulatorProps.setSocialBaseUrl("http://emulator:8090");
        emulatorProps.setVkAuthorizationUri("http://emulator:8090/oauth/vk/authorize");
        emulatorProps.setVkTokenUri("http://emulator:8090/oauth/vk/token");
        SocialConnectClient emulatorClient = new SocialConnectClient(emulatorProps);

        String url = emulatorClient.buildVkAuthorizeUrl("state-1", "challenge", "https://socialposts.ru/cb");

        assertThat(url).contains("scope=groups+wall+photos+video+docs+offline");
        assertThat(url).contains("state=state-1");
        assertThat(url).contains("code_challenge=challenge");
        assertThat(url).contains("code_challenge_method=S256");
        assertThat(url).doesNotContain("prompt=");
    }

    @Test
    void authorizeUrlEncodesConfiguredPublishingMediaScopes() {
        properties.setVkScopes("groups wall photos video docs");

        String url = client.buildVkAuthorizeUrl("state-1", "challenge", "https://socialposts.ru/cb");

        assertThat(url).contains("scope=groups+wall+photos+video+docs");
        assertThat(url).doesNotContain("scope=groups wall");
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
    void vkAppPermissionsReadsTheMaskAndDoesNotThrowOrLogTheToken() {
        Logger logger = (Logger) LoggerFactory.getLogger(SocialConnectClient.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.DEBUG);
        try {
            vkApiServer
                    .expect(requestTo(VK_API + "/method/account.getAppPermissions"))
                    .andExpect(method(HttpMethod.POST))
                    .andExpect(request -> {
                        String body = request.getBody().toString();
                        assertThat(body).contains("access_token=vk2.a.LEAKEDACCESS");
                        assertThat(body).contains("v=");
                    })
                    .andRespond(withSuccess("{\"response\":8192}", MediaType.APPLICATION_JSON));

            assertThat(client.vkAppPermissions("vk2.a.LEAKEDACCESS", "vk-user:42")
                            .orElse(-1))
                    .isEqualTo(8192);

            vkApiServer.reset();
            vkApiServer
                    .expect(requestTo(VK_API + "/method/account.getAppPermissions"))
                    .andRespond(withSuccess("{\"response\":0}", MediaType.APPLICATION_JSON));
            assertThat(client.vkAppPermissions("vk2.a.LEAKEDACCESS", "vk-user:42")
                            .orElse(-1))
                    .isZero();

            vkApiServer.reset();
            vkApiServer
                    .expect(requestTo(VK_API + "/method/account.getAppPermissions"))
                    .andRespond(withSuccess(
                            "{\"error\":{\"error_code\":15,\"error_msg\":\"vk2.a.LEAKEDACCESS\"}}",
                            MediaType.APPLICATION_JSON));
            assertThat(client.vkAppPermissions("vk2.a.LEAKEDACCESS", "vk-user:42")
                            .isEmpty())
                    .isTrue();

            vkApiServer.reset();
            vkApiServer
                    .expect(requestTo(VK_API + "/method/account.getAppPermissions"))
                    .andRespond(withStatus(HttpStatus.BAD_GATEWAY));
            assertThat(client.vkAppPermissions("vk2.a.LEAKEDACCESS", "vk-user:42")
                            .isEmpty())
                    .isTrue();

            String logs = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .reduce("", (left, right) -> left + "\n" + right);
            assertThat(logs).contains("unavailable");
            assertThat(logs).doesNotContain("vk2.a.LEAKEDACCESS");
            assertThat(logs).doesNotContain("LEAKED");
        } finally {
            logger.detachAppender(appender);
        }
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
    void listVkAdminTargetsKeepsEditorGroupsWhenAdminFlagsAreMissing() {
        vkApiServer
                .expect(requestTo(VK_API + "/method/groups.get"))
                .andExpect(
                        request -> assertThat(request.getBody().toString()).contains("filter=admin%2Ceditor%2Cmoder"))
                .andRespond(withSuccess(
                        """
                        {"response":{"count":1,"items":[{"id":77,"name":"Editor Club","screen_name":"editor_club"}]}}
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

        vkApiServer.verify();
        assertThat(targets.getFirst().externalId()).isEqualTo("-77");
        assertThat(targets.getFirst().admin()).isTrue();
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
    void vkMethodCallsUseTheAccountKey() {
        List<String> seen = new ArrayList<>();
        ApiCallThrottle throttle = (ctx, method) -> {
            String key = ctx.socialAccountId() != null ? ctx.socialAccountId().toString() : ctx.externalId();
            seen.add(method + ":" + key);
        };
        RestClient.Builder socialBuilder = RestClient.builder().baseUrl("http://emulator:8090");
        MockRestServiceServer.bindTo(socialBuilder).build();
        RestClient.Builder vkBuilder = RestClient.builder().baseUrl(VK_API);
        MockRestServiceServer vk = MockRestServiceServer.bindTo(vkBuilder).build();
        SocialConnectClient throttled =
                new SocialConnectClientForTest(properties, socialBuilder.build(), vkBuilder.build(), throttle);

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

    @Test
    void listVkAdminTargetsPagesUntilAllGroupsAreLoaded() {
        vkApiServer
                .expect(requestTo(VK_API + "/method/groups.get"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(request -> {
                    String body = request.getBody().toString();
                    assertThat(body).contains("count=1000");
                    assertThat(body).contains("offset=0");
                    assertThat(body).contains("filter=admin%2Ceditor%2Cmoder");
                })
                .andRespond(withSuccess(vkGroupsPage(2500, 0, 1000), MediaType.APPLICATION_JSON));
        vkApiServer
                .expect(requestTo(VK_API + "/method/groups.get"))
                .andExpect(request -> assertThat(request.getBody().toString()).contains("offset=1000"))
                .andRespond(withSuccess(vkGroupsPage(2500, 1000, 1000), MediaType.APPLICATION_JSON));
        vkApiServer
                .expect(requestTo(VK_API + "/method/groups.get"))
                .andExpect(request -> assertThat(request.getBody().toString()).contains("offset=2000"))
                .andRespond(withSuccess(vkGroupsPage(2500, 2000, 500), MediaType.APPLICATION_JSON));
        vkApiServer
                .expect(requestTo(VK_API + "/method/users.get"))
                .andRespond(withSuccess(
                        "{\"response\":[{\"id\":9,\"first_name\":\"A\",\"last_name\":\"B\"}]}",
                        MediaType.APPLICATION_JSON));
        vkApiServer
                .expect(requestTo(VK_API + "/method/users.get"))
                .andRespond(withSuccess("{\"response\":[{\"id\":9}]}", MediaType.APPLICATION_JSON));

        List<SocialConnectClient.RemoteChannel> targets = client.listVkAdminTargets("user-token", "vk-user:9");

        vkApiServer.verify();
        assertThat(targets.stream()
                        .filter(channel -> "group".equals(channel.type()))
                        .count())
                .isEqualTo(2500);
        assertThat(targets.getFirst().externalId()).isEqualTo("-1");
        assertThat(targets.get(2499).externalId()).isEqualTo("-2500");
        assertThat(targets.getLast().type()).isEqualTo("profile");
    }

    @Test
    void listVkAdminTargetsKeepsPagingWhenVkCapsCountAtOneThousand() {
        vkApiServer
                .expect(requestTo(VK_API + "/method/groups.get"))
                .andRespond(withSuccess(vkGroupsPage(1000, 0, 1000), MediaType.APPLICATION_JSON));
        vkApiServer
                .expect(requestTo(VK_API + "/method/groups.get"))
                .andExpect(request -> assertThat(request.getBody().toString()).contains("offset=1000"))
                .andRespond(withSuccess(vkGroupsPage(1000, 1000, 500), MediaType.APPLICATION_JSON));
        vkApiServer
                .expect(requestTo(VK_API + "/method/users.get"))
                .andRespond(withSuccess(
                        "{\"response\":[{\"id\":9,\"first_name\":\"A\",\"last_name\":\"B\"}]}",
                        MediaType.APPLICATION_JSON));
        vkApiServer
                .expect(requestTo(VK_API + "/method/users.get"))
                .andRespond(withSuccess("{\"response\":[{\"id\":9}]}", MediaType.APPLICATION_JSON));

        List<SocialConnectClient.RemoteChannel> targets = client.listVkAdminTargets("user-token", "vk-user:9");

        vkApiServer.verify();
        assertThat(targets.stream()
                        .filter(channel -> "group".equals(channel.type()))
                        .count())
                .isEqualTo(1500);
    }

    @Test
    void listVkAdminTargetsRetriesVkRateLimitInsteadOfStoppingAtTheFirstPage() {
        vkApiServer
                .expect(requestTo(VK_API + "/method/groups.get"))
                .andRespond(withSuccess(vkGroupsPage(1500, 0, 1000), MediaType.APPLICATION_JSON));
        vkApiServer
                .expect(requestTo(VK_API + "/method/groups.get"))
                .andRespond(withSuccess(
                        "{\"error\":{\"error_code\":6,\"error_msg\":\"Too many requests per second\"}}",
                        MediaType.APPLICATION_JSON));
        vkApiServer
                .expect(requestTo(VK_API + "/method/groups.get"))
                .andExpect(request -> assertThat(request.getBody().toString()).contains("offset=1000"))
                .andRespond(withSuccess(vkGroupsPage(1500, 1000, 500), MediaType.APPLICATION_JSON));
        vkApiServer
                .expect(requestTo(VK_API + "/method/users.get"))
                .andRespond(withSuccess(
                        "{\"response\":[{\"id\":9,\"first_name\":\"A\",\"last_name\":\"B\"}]}",
                        MediaType.APPLICATION_JSON));
        vkApiServer
                .expect(requestTo(VK_API + "/method/users.get"))
                .andRespond(withSuccess("{\"response\":[{\"id\":9}]}", MediaType.APPLICATION_JSON));

        List<SocialConnectClient.RemoteChannel> targets = client.listVkAdminTargets("user-token", "vk-user:9");

        vkApiServer.verify();
        assertThat(targets.stream()
                        .filter(channel -> "group".equals(channel.type()))
                        .count())
                .isEqualTo(1500);
    }

    @Test
    void listVkAdminTargetsKeepsPagingWhenFirstPageIsShortOfReportedCount() {
        vkApiServer
                .expect(requestTo(VK_API + "/method/groups.get"))
                .andExpect(request -> {
                    String body = request.getBody().toString();
                    assertThat(body).contains("offset=0");
                    assertThat(body).contains("count=1000");
                })
                .andRespond(withSuccess(vkGroupsPage(1678, 0, 997), MediaType.APPLICATION_JSON));
        vkApiServer
                .expect(requestTo(VK_API + "/method/groups.get"))
                .andExpect(request -> assertThat(request.getBody().toString()).contains("offset=1000"))
                .andRespond(withSuccess(vkGroupsPage(1678, 1000, 678), MediaType.APPLICATION_JSON));
        vkApiServer
                .expect(requestTo(VK_API + "/method/users.get"))
                .andRespond(withSuccess(
                        "{\"response\":[{\"id\":9,\"first_name\":\"A\",\"last_name\":\"B\"}]}",
                        MediaType.APPLICATION_JSON));
        vkApiServer
                .expect(requestTo(VK_API + "/method/users.get"))
                .andRespond(withSuccess("{\"response\":[{\"id\":9}]}", MediaType.APPLICATION_JSON));

        List<SocialConnectClient.RemoteChannel> targets = client.listVkAdminTargets("user-token", "vk-user:9");

        vkApiServer.verify();
        assertThat(targets.stream()
                        .filter(channel -> "group".equals(channel.type()))
                        .count())
                .isEqualTo(1675);
        assertThat(targets.getFirst().externalId()).isEqualTo("-1");
        assertThat(targets.get(996).externalId()).isEqualTo("-997");
        assertThat(targets.get(997).externalId()).isEqualTo("-1001");
        assertThat(targets.get(1674).externalId()).isEqualTo("-1678");
    }

    @Test
    void listVkAdminTargetsPagesBeyondFiveThousandGroups() {
        vkApiServer
                .expect(requestTo(VK_API + "/method/groups.get"))
                .andRespond(withSuccess(vkGroupsPage(5500, 0, 1000), MediaType.APPLICATION_JSON));
        vkApiServer
                .expect(requestTo(VK_API + "/method/groups.get"))
                .andExpect(request -> assertThat(request.getBody().toString()).contains("offset=1000"))
                .andRespond(withSuccess(vkGroupsPage(5500, 1000, 1000), MediaType.APPLICATION_JSON));
        vkApiServer
                .expect(requestTo(VK_API + "/method/groups.get"))
                .andExpect(request -> assertThat(request.getBody().toString()).contains("offset=2000"))
                .andRespond(withSuccess(vkGroupsPage(5500, 2000, 1000), MediaType.APPLICATION_JSON));
        vkApiServer
                .expect(requestTo(VK_API + "/method/groups.get"))
                .andExpect(request -> assertThat(request.getBody().toString()).contains("offset=3000"))
                .andRespond(withSuccess(vkGroupsPage(5500, 3000, 1000), MediaType.APPLICATION_JSON));
        vkApiServer
                .expect(requestTo(VK_API + "/method/groups.get"))
                .andExpect(request -> assertThat(request.getBody().toString()).contains("offset=4000"))
                .andRespond(withSuccess(vkGroupsPage(5500, 4000, 1000), MediaType.APPLICATION_JSON));
        vkApiServer
                .expect(requestTo(VK_API + "/method/groups.get"))
                .andExpect(request -> assertThat(request.getBody().toString()).contains("offset=5000"))
                .andRespond(withSuccess(vkGroupsPage(5500, 5000, 500), MediaType.APPLICATION_JSON));
        vkApiServer
                .expect(requestTo(VK_API + "/method/users.get"))
                .andRespond(withSuccess(
                        "{\"response\":[{\"id\":9,\"first_name\":\"A\",\"last_name\":\"B\"}]}",
                        MediaType.APPLICATION_JSON));
        vkApiServer
                .expect(requestTo(VK_API + "/method/users.get"))
                .andRespond(withSuccess("{\"response\":[{\"id\":9}]}", MediaType.APPLICATION_JSON));

        List<SocialConnectClient.RemoteChannel> targets = client.listVkAdminTargets("user-token", "vk-user:9");

        vkApiServer.verify();
        assertThat(targets.stream()
                        .filter(channel -> "group".equals(channel.type()))
                        .count())
                .isEqualTo(5500);
        assertThat(targets.get(5499).externalId()).isEqualTo("-5500");
    }

    private static String vkGroupsPage(int total, int offset, int size) {
        StringBuilder items = new StringBuilder();
        for (int i = 0; i < size; i++) {
            if (i > 0) {
                items.append(',');
            }
            int id = offset + i + 1;
            items.append("{\"id\":")
                    .append(id)
                    .append(",\"name\":\"G")
                    .append(id)
                    .append("\",\"screen_name\":\"g")
                    .append(id)
                    .append("\",\"is_admin\":1,\"admin_level\":3}");
        }
        return "{\"response\":{\"count\":" + total + ",\"items\":[" + items + "]}}";
    }

    static final class SocialConnectClientForTest extends SocialConnectClient {
        SocialConnectClientForTest(ChannelProperties properties, RestClient social, RestClient vkApi) {
            this(properties, social, vkApi, ApiCallThrottle.NONE);
        }

        SocialConnectClientForTest(
                ChannelProperties properties, RestClient social, RestClient vkApi, ApiCallThrottle throttle) {
            super(properties, throttle, millis -> {});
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
