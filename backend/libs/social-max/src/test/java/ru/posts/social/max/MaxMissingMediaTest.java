package ru.posts.social.max;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import ru.posts.social.api.ChannelContext;
import ru.posts.social.api.ErrorClass;
import ru.posts.social.api.MediaAssetRef;
import ru.posts.social.api.Network;
import ru.posts.social.api.SocialApiException;

class MaxMissingMediaTest {

    @RegisterExtension
    static WireMockExtension wireMock = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    private MaxSocialAdapter adapter;
    private ChannelContext ctx;

    @BeforeEach
    void setUp() {
        MaxAdapterProperties properties = new MaxAdapterProperties();
        properties.setBaseUrl(wireMock.baseUrl());
        properties.setReadTimeout(Duration.ofSeconds(5));
        adapter = new MaxSocialAdapter(properties);
        ctx = new ChannelContext(UUID.randomUUID(), UUID.randomUUID(), "-1001", "bot-token", Network.MAX);
    }

    @Test
    void uploadWithoutContentFailsBeforeSendingRequest() {
        for (byte[] content : new byte[][] {null, new byte[0]}) {
            MediaAssetRef asset = asset(content);
            assertMissing(() -> adapter.uploadMedia(ctx, asset));
        }
        assertThat(wireMock.getAllServeEvents()).isEmpty();
    }

    private static MediaAssetRef asset(byte[] content) {
        return new MediaAssetRef("m1", "image", "image/jpeg", 0, null).withContentBytes(content);
    }

    private static void assertMissing(Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOf(SocialApiException.class)
                .hasMessageContaining("media_object_missing")
                .satisfies(
                        ex -> assertThat(((SocialApiException) ex).errorClass()).isEqualTo(ErrorClass.PERMANENT));
    }
}
