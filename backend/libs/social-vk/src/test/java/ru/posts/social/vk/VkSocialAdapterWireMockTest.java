package ru.posts.social.vk;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.exactly;
import static com.github.tomakehurst.wiremock.client.WireMock.notContaining;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import ru.posts.social.api.ChannelContext;
import ru.posts.social.api.ErrorClass;
import ru.posts.social.api.Network;
import ru.posts.social.api.PostVariantContent;
import ru.posts.social.api.PostVariantMeta;
import ru.posts.social.api.PublishResult;
import ru.posts.social.api.SocialApiException;
import ru.posts.social.api.TokenRefreshRequest;

class VkSocialAdapterWireMockTest {

    @RegisterExtension
    static WireMockExtension wireMock = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    private VkSocialAdapter adapter;
    private ChannelContext ctx;

    @BeforeEach
    void setUp() {
        VkAdapterProperties properties = new VkAdapterProperties();
        properties.setBaseUrl(wireMock.baseUrl());
        properties.setTokenUrl(wireMock.baseUrl() + "/oauth2/auth");
        properties.setReadTimeout(Duration.ofSeconds(5));
        adapter = new VkSocialAdapter(properties, new ObjectMapper());
        ctx = new ChannelContext(UUID.randomUUID(), UUID.randomUUID(), "-100", "token", Network.VK);
    }

    @Test
    void publishSuccess() {
        wireMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/method/wall.post"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"response\":{\"post_id\":42}}")));

        PublishResult result = adapter.publish(ctx, new PostVariantContent("hello"), "guid-1");

        assertThat(result.remotePostId()).isEqualTo("42");
        assertThat(result.remoteUrl()).contains("wall-100_42");
        wireMock.verify(postRequestedFor(urlPathEqualTo("/method/wall.post"))
                .withRequestBody(containing("guid=guid-1"))
                .withRequestBody(containing("owner_id=-100"))
                .withRequestBody(containing("from_group=1")));
    }

    @Test
    void diagnosticsReadOnlyAndBoundToTheRequestedGroup() {
        for (var item : java.util.Map.of(
                        "{\"id\":100,\"can_post\":1}", VkSocialAdapter.GroupPostAccess.ALLOWED,
                        "{\"id\":100,\"can_post\":0}", VkSocialAdapter.GroupPostAccess.DENIED,
                        "{\"id\":100}", VkSocialAdapter.GroupPostAccess.UNKNOWN,
                        "{\"id\":99,\"can_post\":1}", VkSocialAdapter.GroupPostAccess.UNKNOWN)
                .entrySet()) {
            wireMock.stubFor(
                    com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/method/groups.getById"))
                            .willReturn(aResponse()
                                    .withHeader("Content-Type", "application/json")
                                    .withBody("{\"response\":{\"groups\":[" + item.getKey() + "]}}")));
            assertThat(adapter.inspectGroupAccess(ctx)).isEqualTo(item.getValue());
        }
        wireMock.verify(
                exactly(4),
                postRequestedFor(urlPathEqualTo("/method/groups.getById"))
                        .withRequestBody(containing("fields=can_post"))
                        .withRequestBody(containing("group_id=100")));
        wireMock.verify(exactly(0), postRequestedFor(urlPathEqualTo("/method/wall.post")));
    }

    @Test
    void personalProfileDoesNotSendFromGroup() {
        wireMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/method/wall.post"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"response\":{\"post_id\":9}}")));
        ChannelContext profile = new ChannelContext(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "1001",
                "classic-user-token",
                Network.VK,
                null,
                "profile",
                "active");

        adapter.publish(profile, new PostVariantContent("hello"), "guid-profile");

        wireMock.verify(postRequestedFor(urlPathEqualTo("/method/wall.post"))
                .withRequestBody(containing("owner_id=1001"))
                .withRequestBody(notContaining("from_group=")));
    }

    @Test
    void personalProfileCommentDoesNotSendFromGroup() {
        wireMock.stubFor(
                com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/method/wall.createComment"))
                        .willReturn(aResponse()
                                .withHeader("Content-Type", "application/json")
                                .withBody("{\"response\":{\"comment_id\":3}}")));
        ChannelContext profile = new ChannelContext(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "1001",
                "classic-user-token",
                Network.VK,
                null,
                "profile",
                "active");

        adapter.comment(profile, "9", "hello", List.of());

        wireMock.verify(postRequestedFor(urlPathEqualTo("/method/wall.createComment"))
                .withRequestBody(containing("owner_id=1001"))
                .withRequestBody(containing("post_id=9"))
                .withRequestBody(notContaining("from_group=")));
    }

    @Test
    void vkIdTokenOnProfileIsBlockedBeforeWallPost() {
        ChannelContext profile = new ChannelContext(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "1001",
                "vk2.a.profile-token",
                Network.VK,
                null,
                "profile",
                "active");

        assertThatThrownBy(() -> adapter.publish(profile, new PostVariantContent("hello"), "guid-blocked"))
                .isInstanceOf(SocialApiException.class)
                .satisfies(ex -> {
                    SocialApiException api = (SocialApiException) ex;
                    assertThat(api.errorClass()).isEqualTo(ErrorClass.PERMANENT);
                    assertThat(api.providerCode()).isEmpty();
                    assertThat(api.reasonCode()).contains("vk_profile_unsupported");
                    assertThat(api.getMessage()).isEqualTo(VkWallPostGate.BLOCK_MESSAGE);
                });
        wireMock.verify(exactly(0), postRequestedFor(urlPathEqualTo("/method/wall.post")));
    }

    @Test
    void error1051IsAuthNotPermanent() {
        wireMock.stubFor(
                com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/method/wall.post"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"error\":{\"error_code\":1051,\"error_msg\":\"Method is not available for this profile type\"}}")));

        assertThatThrownBy(() -> adapter.publish(ctx, new PostVariantContent("x"), "g"))
                .isInstanceOf(SocialApiException.class)
                .satisfies(ex -> {
                    SocialApiException api = (SocialApiException) ex;
                    assertThat(api.errorClass()).isEqualTo(ErrorClass.AUTH);
                    assertThat(api.providerCode()).contains("1051");
                    assertThat(api.errorClass()).isNotEqualTo(ErrorClass.PERMANENT);
                    assertThat(api.getMessage()).isEqualTo(VkWallPostGate.COMMUNITY_WALL_MESSAGE);
                });
    }

    @Test
    void publishDateIsSentForPostponedGrabberPosts() {
        long publishDate = Instant.now().plusSeconds(3600).getEpochSecond();
        wireMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/method/wall.post"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"response\":{\"post_id\":7}}")));

        PostVariantContent content = new PostVariantContent(
                "later", null, null, null, null, Map.of(PostVariantMeta.OPTIONS, Map.of("vkPublishDate", publishDate)));
        PublishResult result = adapter.publish(ctx, content, "guid-later");

        assertThat(result.remotePostId()).isEqualTo("7");
        wireMock.verify(postRequestedFor(urlPathEqualTo("/method/wall.post"))
                .withRequestBody(containing("publish_date=" + publishDate)));
    }

    @Test
    void wallRepostUsesObjectAndGroup() {
        wireMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/method/wall.get"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"response\":{\"count\":0,\"items\":[]}}")));
        wireMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/method/wall.repost"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"response\":{\"success\":1,\"post_id\":11}}")));

        PostVariantContent content = new PostVariantContent(
                "comment",
                null,
                null,
                null,
                null,
                Map.of(
                        PostVariantMeta.OPTIONS,
                        Map.of(
                                "vkPublishDate",
                                Instant.now().plusSeconds(3600).getEpochSecond(),
                                "repost",
                                Map.of("object", "wall-5_9", "message", "comment"))));
        PublishResult result = adapter.publish(ctx, content, "guid-repost");

        assertThat(result.remotePostId()).isEqualTo("11");
        wireMock.verify(postRequestedFor(urlPathEqualTo("/method/wall.repost"))
                .withRequestBody(containing("object=wall-5_9"))
                .withRequestBody(containing("group_id=100"))
                .withRequestBody(containing("message=comment"))
                .withRequestBody(notContaining("guid="))
                .withRequestBody(notContaining("publish_date")));
    }

    @Test
    void repostRetryMatchesPublishedCopyHistory() {
        wireMock.stubFor(
                com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/method/wall.get"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"response\":{\"items\":[{\"id\":11,\"text\":\"comment\",\"copy_history\":[{\"owner_id\":-5,\"id\":9}]}]}}")));
        wireMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/method/wall.repost"))
                .willReturn(aResponse().withStatus(500)));

        PostVariantContent content = new PostVariantContent(
                "comment",
                null,
                null,
                null,
                null,
                Map.of(PostVariantMeta.OPTIONS, Map.of("repost", Map.of("object", "wall-5_9", "message", "comment"))));
        PublishResult result = adapter.publish(ctx, content, "guid-repost");

        assertThat(result.remotePostId()).isEqualTo("11");
        wireMock.verify(exactly(0), postRequestedFor(urlPathEqualTo("/method/wall.repost")));
    }

    @Test
    void http5xxIsRetryable() {
        wireMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/method/wall.post"))
                .willReturn(aResponse()
                        .withStatus(500)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":\"server\"}")));

        assertThatThrownBy(() -> adapter.publish(ctx, new PostVariantContent("x"), "g"))
                .isInstanceOf(SocialApiException.class)
                .satisfies(
                        ex -> assertThat(((SocialApiException) ex).errorClass()).isEqualTo(ErrorClass.RETRYABLE));
        assertThat(adapter.classifyError(new SocialApiException(ErrorClass.RETRYABLE, "x")))
                .isEqualTo(ErrorClass.RETRYABLE);
    }

    @Test
    void floodControlIsRateLimited() {
        wireMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/method/wall.post"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":{\"error_code\":9,\"error_msg\":\"Flood control\"}}")));

        assertThatThrownBy(() -> adapter.publish(ctx, new PostVariantContent("x"), "g"))
                .isInstanceOf(SocialApiException.class)
                .satisfies(ex -> {
                    SocialApiException api = (SocialApiException) ex;
                    assertThat(api.errorClass()).isEqualTo(ErrorClass.RATE_LIMITED);
                    assertThat(api.retryAfter()).contains(Duration.ofMinutes(15));
                });
    }

    @Test
    void tooManyRequestsPerSecondBacksOffBriefly() {
        wireMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/method/wall.post"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":{\"error_code\":6,\"error_msg\":\"Too many requests per second\"}}")));

        assertThatThrownBy(() -> adapter.publish(ctx, new PostVariantContent("x"), "g"))
                .isInstanceOf(SocialApiException.class)
                .satisfies(ex -> {
                    SocialApiException api = (SocialApiException) ex;
                    assertThat(api.errorClass()).isEqualTo(ErrorClass.RATE_LIMITED);
                    assertThat(api.retryAfter()).contains(Duration.ofSeconds(5));
                });
    }

    @Test
    void dailyRateLimitIsTemporary() {
        wireMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/method/wall.post"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":{\"error_code\":29,\"error_msg\":\"Rate limit reached\"}}")));

        assertThatThrownBy(() -> adapter.publish(ctx, new PostVariantContent("x"), "g"))
                .isInstanceOf(SocialApiException.class)
                .satisfies(ex -> {
                    SocialApiException api = (SocialApiException) ex;
                    assertThat(api.errorClass()).isEqualTo(ErrorClass.RATE_LIMITED);
                    assertThat(api.retryAfter()).contains(Duration.ofHours(1));
                });
    }

    @Test
    void http429IsRateLimited() {
        wireMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/method/wall.post"))
                .willReturn(aResponse().withStatus(429)));

        assertThatThrownBy(() -> adapter.publish(ctx, new PostVariantContent("x"), "g"))
                .isInstanceOf(SocialApiException.class)
                .satisfies(
                        ex -> assertThat(((SocialApiException) ex).errorClass()).isEqualTo(ErrorClass.RATE_LIMITED));
    }

    @Test
    void authErrors() {
        wireMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/method/wall.post"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":{\"error_code\":5,\"error_msg\":\"User authorization failed\"}}")));

        assertThatThrownBy(() -> adapter.publish(ctx, new PostVariantContent("x"), "g"))
                .isInstanceOf(SocialApiException.class)
                .satisfies(
                        ex -> assertThat(((SocialApiException) ex).errorClass()).isEqualTo(ErrorClass.AUTH));

        assertThat(adapter.classifyError(new SocialApiException(ErrorClass.AUTH, "auth", 401, null, null)))
                .isEqualTo(ErrorClass.AUTH);
    }

    @Test
    void http403WithoutBodyIsAuthNotAScopeDenial() {
        wireMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/method/wall.post"))
                .willReturn(aResponse().withStatus(403)));

        assertThatThrownBy(() -> adapter.publish(ctx, new PostVariantContent("x"), "g"))
                .isInstanceOf(SocialApiException.class)
                .satisfies(ex -> {
                    SocialApiException social = (SocialApiException) ex;
                    assertThat(social.errorClass()).isEqualTo(ErrorClass.AUTH);
                    assertThat(social.reasonCode()).isEmpty();
                    assertThat(social.providerSubcode()).isEmpty();
                });
    }

    @Test
    void http200WithVkBody15Subcode1133ReachesClassifier() {
        wireMock.stubFor(
                com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/method/wall.post"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"error\":{\"error_code\":15,\"error_subcode\":1133,"
                                                        + "\"error_msg\":\"no access to call this method. It cannot be called with current scopes\"}}")));

        ChannelContext scoped = new ChannelContext(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "-100",
                "vk2.a.FIXTURE",
                Network.VK,
                null,
                "group",
                "active",
                UUID.randomUUID(),
                java.util.Set.of("wall", "groups"),
                7);

        assertThatThrownBy(() -> adapter.publish(scoped, new PostVariantContent("text only"), "guid-1"))
                .isInstanceOf(SocialApiException.class)
                .satisfies(ex -> {
                    SocialApiException social = (SocialApiException) ex;
                    assertThat(social.errorClass()).isEqualTo(ErrorClass.PERMISSION);
                    assertThat(social.method()).contains("wall.post");
                    assertThat(social.providerCode()).contains("15");
                    assertThat(social.providerSubcode()).contains("1133");
                    assertThat(social.reasonCode()).contains("token_scope_denied:wall");
                    assertThat(social.tokenVersion()).contains(7);
                    assertThat(social.getMessage()).doesNotContain("FIXTURE");
                });
    }

    @Test
    void http403WithVkBodyIsClassifiedAndDoesNotBecomeReauth() {
        wireMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/method/wall.post"))
                .willReturn(aResponse()
                        .withStatus(403)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":{\"error_code\":15,\"error_subcode\":1133,"
                                + "\"error_msg\":\"no access\",\"request_params\":["
                                + "{\"key\":\"method\",\"value\":\"wall.post\"},"
                                + "{\"key\":\"access_token\",\"value\":\"vk2.a.LEAKED\"}]}}")));

        assertThatThrownBy(() -> adapter.publish(ctx, new PostVariantContent("x"), "g"))
                .isInstanceOf(SocialApiException.class)
                .satisfies(ex -> {
                    SocialApiException social = (SocialApiException) ex;
                    assertThat(social.errorClass()).isEqualTo(ErrorClass.PERMISSION);
                    assertThat(social.reasonCode()).contains("token_scope_denied:wall");
                    assertThat(social.providerSubcode()).contains("1133");
                    assertThat(social.method()).contains("wall.post");
                    assertThat(social.getMessage()).doesNotContain("LEAKED");
                    assertThat(social.getCause()).isNull();
                });
    }

    @Test
    void timeoutIsUnknownOutcome() {
        VkAdapterProperties shortTimeout = new VkAdapterProperties();
        shortTimeout.setBaseUrl(wireMock.baseUrl());
        shortTimeout.setReadTimeout(Duration.ofMillis(200));
        VkSocialAdapter slowAdapter = new VkSocialAdapter(shortTimeout, new ObjectMapper());
        wireMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/method/wall.post"))
                .willReturn(aResponse().withFixedDelay(800).withStatus(200).withBody("{}")));

        assertThatThrownBy(() -> slowAdapter.publish(ctx, new PostVariantContent("x"), "g"))
                .isInstanceOf(SocialApiException.class)
                .satisfies(ex -> {
                    ErrorClass clazz = ((SocialApiException) ex).errorClass();
                    assertThat(clazz).isIn(ErrorClass.UNKNOWN_OUTCOME, ErrorClass.RETRYABLE);
                    assertThat(slowAdapter.classifyError(ex)).isEqualTo(clazz);
                });
    }

    @Test
    void classifyErrorForHttpStatuses() {
        wireMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/method/wall.post"))
                .willReturn(aResponse().withStatus(500)));
        try {
            adapter.publish(ctx, new PostVariantContent("x"), "g");
        } catch (SocialApiException ex) {
            assertThat(adapter.classifyError(ex)).isEqualTo(ErrorClass.RETRYABLE);
        }

        wireMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/method/wall.post"))
                .willReturn(aResponse().withStatus(401)));
        try {
            adapter.publish(ctx, new PostVariantContent("x"), "g");
        } catch (SocialApiException ex) {
            assertThat(adapter.classifyError(ex)).isEqualTo(ErrorClass.AUTH);
        }
    }

    @Test
    void refreshTokenSuccess() {
        wireMock.stubFor(
                com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/oauth2/auth"))
                        .withRequestBody(containing("grant_type=refresh_token"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"access_token\":\"new-access\",\"refresh_token\":\"new-refresh\",\"expires_in\":3600,\"state\":\"state-32-chars-aaaaaaaaaaaa\"}")));

        var tokens = adapter.refreshToken(new TokenRefreshRequest(
                "old-refresh", "vk", "user-1", "54917886", "device-1", "state-32-chars-aaaaaaaaaaaa"));

        assertThat(tokens).isPresent();
        assertThat(tokens.get().accessToken()).isEqualTo("new-access");
        assertThat(tokens.get().refreshToken()).isEqualTo("new-refresh");
        wireMock.verify(postRequestedFor(urlPathEqualTo("/oauth2/auth"))
                .withRequestBody(containing("grant_type=refresh_token"))
                .withRequestBody(containing("refresh_token=old-refresh"))
                .withRequestBody(containing("client_id=54917886"))
                .withRequestBody(containing("device_id=device-1"))
                .withRequestBody(containing("state=state-32-chars-aaaaaaaaaaaa")));
    }
}
