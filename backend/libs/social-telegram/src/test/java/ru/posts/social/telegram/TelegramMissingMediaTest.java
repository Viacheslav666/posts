package ru.posts.social.telegram;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import ru.posts.social.api.ChannelContext;
import ru.posts.social.api.ErrorClass;
import ru.posts.social.api.MediaAssetRef;
import ru.posts.social.api.Network;
import ru.posts.social.api.PostVariantContent;
import ru.posts.social.api.PostVariantMeta;
import ru.posts.social.api.SocialApiException;

class TelegramMissingMediaTest {

    @RegisterExtension
    static WireMockExtension wireMock = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    private TelegramSocialAdapter adapter;
    private ChannelContext ctx;

    @BeforeEach
    void setUp() {
        TelegramAdapterProperties properties = new TelegramAdapterProperties();
        properties.setBaseUrl(wireMock.baseUrl());
        properties.setReadTimeout(Duration.ofSeconds(5));
        adapter = new TelegramSocialAdapter(properties, new ObjectMapper());
        ctx = new ChannelContext(UUID.randomUUID(), UUID.randomUUID(), "-1001", "bot-token", Network.TG);
    }

    @Test
    void uploadWithoutContentFailsBeforeSendingRequest() {
        for (byte[] content : new byte[][] {null, new byte[0]}) {
            MediaAssetRef asset = asset(content);
            assertMissing(() -> adapter.uploadMedia(ctx, asset));
        }
        assertThat(wireMock.getAllServeEvents()).isEmpty();
    }

    @Test
    void publishWithoutContentFailsBeforeSendingRequest() {
        for (byte[] content : new byte[][] {null, new byte[0]}) {
            PostVariantContent post =
                    new PostVariantContent("hi").withMeta(Map.of(PostVariantMeta.MEDIA, List.of(asset(content))));
            assertMissing(() -> adapter.publish(ctx, post, "idem-missing"));
            PostVariantContent album = new PostVariantContent("hi")
                    .withMeta(Map.of(PostVariantMeta.MEDIA, List.of(asset(new byte[] {1, 2}), asset(content))));
            assertMissing(() -> adapter.publish(ctx, album, "idem-missing-album"));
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
