package ru.posts.social.vk;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import ru.posts.social.api.ChannelContext;
import ru.posts.social.api.ErrorClass;
import ru.posts.social.api.Network;
import ru.posts.social.api.PostVariantContent;
import ru.posts.social.api.SocialApiException;

class VkSocialAdapterTest {

    @RegisterExtension
    static WireMockExtension wireMock = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    private VkSocialAdapter adapter;

    @BeforeEach
    void setUp() {
        VkAdapterProperties properties = new VkAdapterProperties();
        properties.setBaseUrl(wireMock.baseUrl());
        properties.setTokenUrl(wireMock.baseUrl() + "/oauth2/auth");
        properties.setReadTimeout(Duration.ofSeconds(5));
        adapter = new VkSocialAdapter(properties, new ObjectMapper());
        wireMock.stubFor(
                com.github.tomakehurst.wiremock.client.WireMock.post(urlPathEqualTo("/method/wall.post"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"error\":{\"error_code\":1051,\"error_msg\":\"Method is not available for this profile type\"}}")));
    }

    @Test
    void wallPost1051OnPersonalProfileUsesPersonalPageMessage() {
        ChannelContext profile = new ChannelContext(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "1001",
                "classic-user-token",
                Network.VK,
                null,
                "profile",
                "active");

        assertThatThrownBy(() -> adapter.publish(profile, new PostVariantContent("hello"), "guid-profile-1051"))
                .isInstanceOf(SocialApiException.class)
                .satisfies(ex -> {
                    SocialApiException api = (SocialApiException) ex;
                    assertThat(api.errorClass()).isEqualTo(ErrorClass.AUTH);
                    assertThat(api.providerCode()).contains("1051");
                    assertThat(api.getMessage()).isEqualTo(VkWallPostGate.BLOCK_MESSAGE);
                    assertThat(api.getMessage()).doesNotContain(VkWallPostGate.COMMUNITY_WALL_MESSAGE);
                });
    }

    @Test
    void wallPost1051OnCommunityUsesWallScopeReconnectMessage() {
        ChannelContext community = new ChannelContext(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "-100",
                "vk2.a.refreshed-token",
                Network.VK,
                null,
                "group",
                "active");

        assertThatThrownBy(() -> adapter.publish(community, new PostVariantContent("hello"), "guid-community-1051"))
                .isInstanceOf(SocialApiException.class)
                .satisfies(ex -> {
                    SocialApiException api = (SocialApiException) ex;
                    assertThat(api.errorClass()).isEqualTo(ErrorClass.AUTH);
                    assertThat(api.providerCode()).contains("1051");
                    assertThat(api.getMessage()).isEqualTo(VkWallPostGate.COMMUNITY_WALL_MESSAGE);
                    assertThat(api.getMessage()).doesNotContain("личную страницу");
                    assertThat(api.getMessage()).doesNotContain("—");
                });
    }
}
