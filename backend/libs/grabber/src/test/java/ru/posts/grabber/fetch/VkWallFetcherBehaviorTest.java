package ru.posts.grabber.fetch;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.exactly;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import ru.posts.ratelimit.RateLimitDecision;
import ru.posts.ratelimit.SocialRateLimiter;

class VkWallFetcherBehaviorTest {

    @RegisterExtension
    static WireMockExtension vk = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    private VkWallFetcher fetcher;

    @BeforeEach
    void setUp() {
        fetcher = new VkWallFetcher(new ObjectMapper(), vk.baseUrl(), "5.199", 3, 0);
    }

    @Test
    void malformedResponseIsNotAnEmptyWall() {
        vk.stubFor(post(urlPathEqualTo("/method/wall.get")).willReturn(json("{\"response\":{\"count\":1}}")));

        VkWallFetcher.WallPage page = fetcher.fetchPage("-123", "secret-token", 20, 0);

        assertThat(page.malformed()).isTrue();
        assertThat(page.ok()).isFalse();
        assertThat(page.items()).isEmpty();
        assertThatThrownBy(() -> fetcher.fetch("-123", "secret-token", 20))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("malformed");
    }

    @Test
    void emptyItemsArrayIsAnEmptyWall() {
        vk.stubFor(post(urlPathEqualTo("/method/wall.get")).willReturn(json("{\"response\":{\"items\":[]}}")));

        VkWallFetcher.WallPage page = fetcher.fetchPage("-123", "secret-token", 20, 0);

        assertThat(page.ok()).isTrue();
        assertThat(page.malformed()).isFalse();
        assertThat(page.items()).isEmpty();
    }

    @Test
    void rateLimitIsRetriedThenSucceeds() {
        vk.stubFor(post(urlPathEqualTo("/method/wall.get"))
                .inScenario("retry")
                .whenScenarioStateIs(STARTED)
                .willReturn(json("{\"error\":{\"error_code\":6,\"error_msg\":\"too many secret-token\"}}"))
                .willSetStateTo("once"));
        vk.stubFor(post(urlPathEqualTo("/method/wall.get"))
                .inScenario("retry")
                .whenScenarioStateIs("once")
                .willReturn(json("{\"error\":{\"error_code\":6,\"error_msg\":\"too many\"}}"))
                .willSetStateTo("ok"));
        vk.stubFor(
                post(urlPathEqualTo("/method/wall.get"))
                        .inScenario("retry")
                        .whenScenarioStateIs("ok")
                        .willReturn(
                                json(
                                        "{\"response\":{\"items\":[{\"id\":7,\"owner_id\":-123,\"text\":\"hi\",\"date\":1700000000}]}}")));

        VkWallFetcher.WallPage page = fetcher.fetchPageWithRetry("-123", "secret-token", 20, 0);

        assertThat(page.ok()).isTrue();
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().getFirst().sourcePermalink()).isEqualTo("https://vk.com/wall-123_7");
        vk.verify(exactly(3), postRequestedFor(urlPathEqualTo("/method/wall.get")));
    }

    @Test
    void errorMessageDoesNotKeepTheToken() {
        vk.stubFor(post(urlPathEqualTo("/method/wall.get"))
                .willReturn(json("{\"error\":{\"error_code\":5,\"error_msg\":\"bad access_token=secret-token\"}}")));

        VkWallFetcher.WallPage page = fetcher.fetchPage("-123", "secret-token", 20, 0);

        assertThat(page.errorCode()).isEqualTo(5);
        assertThat(page.errorMsg()).doesNotContain("secret-token");
    }

    @Test
    void personalPageIsRejected() {
        vk.stubFor(post(urlPathEqualTo("/method/utils.resolveScreenName"))
                .willReturn(json("{\"response\":{\"type\":\"user\",\"object_id\":5}}")));

        assertThatThrownBy(() -> fetcher.resolveCommunityOwnerId("durov", "secret-token"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Личные страницы не поддерживаются");
    }

    @Test
    void extendedWallUsesCommunityNameFromGroups() {
        vk.stubFor(post(urlPathEqualTo("/method/wall.get"))
                .willReturn(json(
                        "{\"response\":{\"items\":[{\"id\":7189,\"owner_id\":-179558469,\"text\":\"hi\",\"date\":1700000000}],"
                                + "\"groups\":[{\"id\":179558469,\"name\":\"Городские новости\"}]}}")));

        VkWallFetcher.WallPage page = fetcher.fetchPage("-179558469", "secret-token", 20, 0);

        assertThat(page.ok()).isTrue();
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().getFirst().sourceName()).isEqualTo("Городские новости");
        assertThat(page.items().getFirst().sourceId()).isEqualTo("-179558469");
    }

    @Test
    void missingGroupsFallsBackToSourceId() {
        vk.stubFor(
                post(urlPathEqualTo("/method/wall.get"))
                        .willReturn(
                                json(
                                        "{\"response\":{\"items\":[{\"id\":7,\"owner_id\":-123,\"text\":\"hi\",\"date\":1700000000}]}}")));

        VkWallFetcher.WallPage page = fetcher.fetchPage("-123", "secret-token", 20, 0);

        assertThat(page.items().getFirst().sourceName()).isEqualTo("-123");
    }

    @Test
    void communityScreenNameResolvesToOwnerId() {
        vk.stubFor(post(urlPathEqualTo("/method/utils.resolveScreenName"))
                .willReturn(json("{\"response\":{\"type\":\"group\",\"object_id\":9001}}")));

        assertThat(fetcher.resolveCommunityOwnerId("team", "secret-token")).isEqualTo("-9001");
    }

    @Test
    void rateLimitReachedIsNotRetried() {
        vk.stubFor(post(urlPathEqualTo("/method/wall.get"))
                .willReturn(json("{\"error\":{\"error_code\":29,\"error_msg\":\"Rate limit reached\"}}")));

        VkWallFetcher.WallPage page = fetcher.fetchPageWithRetry("-123", "secret-token", 20, 0);

        assertThat(page.errorCode()).isEqualTo(29);
        vk.verify(exactly(1), postRequestedFor(urlPathEqualTo("/method/wall.get")));
    }

    @Test
    void floodControlIsNotRetried() {
        vk.stubFor(post(urlPathEqualTo("/method/wall.get"))
                .willReturn(json("{\"error\":{\"error_code\":9,\"error_msg\":\"Flood control\"}}")));

        VkWallFetcher.WallPage page = fetcher.fetchPageWithRetry("-123", "secret-token", 20, 0);

        assertThat(page.errorCode()).isEqualTo(9);
        vk.verify(exactly(1), postRequestedFor(urlPathEqualTo("/method/wall.get")));
    }

    @Test
    void tokenCooldownDoesNotCallVk() {
        SocialRateLimiter limiter = new SocialRateLimiter() {
            @Override
            public RateLimitDecision tryAcquire(String network, String socialAccountId, String externalChatId) {
                return RateLimitDecision.allow();
            }

            @Override
            public Instant penaltyUntil(String network, String socialAccountId) {
                return Instant.now().plus(Duration.ofHours(1));
            }
        };
        VkWallFetcher limited = new VkWallFetcher(new ObjectMapper(), vk.baseUrl(), "5.199", 3, 0, limiter);

        VkWallFetcher.WallPage page = limited.fetchPageWithRetry("-123", "secret-token", 20, 0);

        assertThat(page.errorCode()).isEqualTo(29);
        vk.verify(0, postRequestedFor(urlPathEqualTo("/method/wall.get")));
    }

    @Test
    void limiterDenialDoesNotCallVk() {
        SocialRateLimiter limiter = (network, account, chat) -> RateLimitDecision.deny(Duration.ofSeconds(30));
        VkWallFetcher limited = new VkWallFetcher(new ObjectMapper(), vk.baseUrl(), "5.199", 1, 0, limiter);

        VkWallFetcher.WallPage page = limited.fetchPage("-123", "secret-token", 20, 0);

        assertThat(page.errorCode()).isEqualTo(6);
        vk.verify(0, postRequestedFor(urlPathEqualTo("/method/wall.get")));
    }

    private static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder json(String body) {
        return aResponse().withHeader("Content-Type", "application/json").withBody(body);
    }
}
