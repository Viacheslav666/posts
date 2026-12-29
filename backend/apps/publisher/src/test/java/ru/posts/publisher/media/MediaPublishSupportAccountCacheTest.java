package ru.posts.publisher.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import ru.posts.persistence.jdbc.AccountMediaCacheJdbc;
import ru.posts.persistence.jdbc.ChannelMediaCacheJdbc;
import ru.posts.persistence.jdbc.MediaAssetLoadJdbc;
import ru.posts.persistence.jdbc.PublicationClaim;
import ru.posts.social.api.ChannelContext;
import ru.posts.social.api.MediaAssetRef;
import ru.posts.social.api.Network;
import ru.posts.social.api.NetworkCapabilities;
import ru.posts.social.api.PostVariantContent;
import ru.posts.social.api.PostVariantMeta;
import ru.posts.social.api.RemoteMediaRef;
import ru.posts.social.api.SocialAdapter;
import ru.posts.social.api.SocialApiException;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;

class MediaPublishSupportAccountCacheTest {

    @Test
    void reusesAccountCacheWithoutUploadingAgain() {
        UUID workspaceId = UUID.randomUUID();
        UUID channelId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID assetId = UUID.randomUUID();

        MediaAssetLoadJdbc assets = mock(MediaAssetLoadJdbc.class);
        ChannelMediaCacheJdbc channelCache = mock(ChannelMediaCacheJdbc.class);
        AccountMediaCacheJdbc accountCache = mock(AccountMediaCacheJdbc.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<S3Client> s3 = mock(ObjectProvider.class);
        PublisherS3Properties s3Properties = new PublisherS3Properties();
        s3Properties.setEnabled(false);

        when(assets.findReady(eq(workspaceId), any()))
                .thenReturn(List.of(
                        new MediaAssetLoadJdbc.MediaAssetRow(assetId, "photo", "image/jpeg", 4, "sha", "k", "ready")));
        when(channelCache.find(channelId, assetId)).thenReturn(Optional.empty());
        when(accountCache.find(accountId, assetId))
                .thenReturn(Optional.of(new AccountMediaCacheJdbc.CachedMedia(
                        "photo-1_99", "photo", Instant.now().plusSeconds(60))));

        MediaPublishSupport support =
                new MediaPublishSupport(assets, channelCache, accountCache, new ObjectMapper(), s3, s3Properties);
        SocialAdapter adapter = mock(SocialAdapter.class);
        when(adapter.capabilities()).thenReturn(new NetworkCapabilities(Network.VK, true, true, true, Map.of()));

        PublicationClaim claim = claim(workspaceId, channelId, assetId);
        ChannelContext ctx = new ChannelContext(
                workspaceId, channelId, "-100", "token", Network.VK, null, "group", "active", accountId, Set.of());

        MediaPublishSupport.EnrichResult result =
                support.enrichDetailed(claim, new PostVariantContent("hi"), adapter, ctx, true, Set.of("photos"));

        assertThat(result.usedAccountCachedMedia()).isTrue();
        assertThat(PostVariantMeta.attachments(result.content().meta())).containsExactly("photo-1_99");
        verify(adapter, never()).uploadMedia(any(), any());
    }

    @Test
    void videoAndDocumentsHaveSeparateUploadPermissions() {
        assertThat(ru.posts.social.vk.VkSocialAdapter.uploadScope(
                        new ru.posts.social.api.MediaAssetRef("v", "video", "video/mp4", 1, "h")))
                .isEqualTo("video");
        assertThat(ru.posts.social.vk.VkSocialAdapter.uploadScope(
                        new ru.posts.social.api.MediaAssetRef("d", "doc", "image/png", 1, "h")))
                .isEqualTo("docs");
    }

    @Test
    void fallbackUploadsIntoTheTargetGroup() {
        UUID workspaceId = UUID.randomUUID();
        UUID channelId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID assetId = UUID.randomUUID();

        MediaAssetLoadJdbc assets = mock(MediaAssetLoadJdbc.class);
        ChannelMediaCacheJdbc channelCache = mock(ChannelMediaCacheJdbc.class);
        AccountMediaCacheJdbc accountCache = mock(AccountMediaCacheJdbc.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<S3Client> s3 = mock(ObjectProvider.class);
        PublisherS3Properties s3Properties = new PublisherS3Properties();
        s3Properties.setEnabled(true);
        S3Client client = mock(S3Client.class);
        when(s3.getIfAvailable()).thenReturn(client);
        byte[] image = jpeg();
        when(client.getObject(any(GetObjectRequest.class))).thenReturn(response(image));

        when(assets.findReady(eq(workspaceId), any()))
                .thenReturn(List.of(new MediaAssetLoadJdbc.MediaAssetRow(
                        assetId, "photo", "image/jpeg", image.length, null, "k", "ready")));
        when(channelCache.find(channelId, assetId)).thenReturn(Optional.empty());
        when(accountCache.find(accountId, assetId))
                .thenReturn(Optional.of(new AccountMediaCacheJdbc.CachedMedia(
                        "photo-1_99", "photo", Instant.now().plusSeconds(60))));

        MediaPublishSupport support =
                new MediaPublishSupport(assets, channelCache, accountCache, new ObjectMapper(), s3, s3Properties);
        SocialAdapter adapter = mock(SocialAdapter.class);
        when(adapter.capabilities()).thenReturn(new NetworkCapabilities(Network.VK, true, true, true, Map.of()));
        when(adapter.uploadMedia(any(), any())).thenReturn(new RemoteMediaRef("photo-100_5", "photo"));

        PublicationClaim claim = claim(workspaceId, channelId, assetId);
        ChannelContext ctx = new ChannelContext(
                workspaceId, channelId, "-100", "token", Network.VK, null, "group", "active", accountId, Set.of());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> support.enrichDetailed(
                        claim, new PostVariantContent("hi"), adapter, ctx, false, Set.of("photos")))
                .isInstanceOfSatisfying(ru.posts.social.api.SocialApiException.class, failure -> {
                    assertThat(failure.providerCode()).isEmpty();
                    assertThat(failure.reasonCode()).contains("missing_scope:photos");
                });
        verify(adapter, never()).uploadMedia(any(), any());

        MediaPublishSupport.EnrichResult result = support.enrichDetailed(
                claim, new PostVariantContent("hi"), adapter, ctx, false, Set.of("video", "docs"));

        assertThat(result.usedAccountCachedMedia()).isFalse();
        assertThat(PostVariantMeta.attachments(result.content().meta())).containsExactly("photo-100_5");
        verify(adapter).uploadMedia(any(), any());
        verify(accountCache, never()).upsert(any(), any(), any(), any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void distinguishesStorageErrorsWithoutExposingKeys() {
        ObjectProvider<S3Client> provider = mock(ObjectProvider.class);
        var config = new PublisherS3Properties();
        config.setEnabled(true);
        var client = mock(S3Client.class);
        when(provider.getIfAvailable()).thenReturn(client);
        var support = new MediaPublishSupport(null, null, null, new ObjectMapper(), provider, config);
        var asset = new MediaAssetRef("1", "image", "image/jpeg", 0, null, "private-key", null);
        for (var entry : Map.of(
                        403,
                        "media_storage_forbidden",
                        404,
                        "media_object_missing",
                        429,
                        "media_read_retryable",
                        500,
                        "media_read_retryable")
                .entrySet()) {
            org.mockito.Mockito.doThrow(software.amazon.awssdk.services.s3.model.S3Exception.builder()
                            .statusCode(entry.getKey())
                            .message("private-key")
                            .build())
                    .when(client)
                    .getObject(any(GetObjectRequest.class));
            assertThatThrownBy(() -> support.ensureBytes(asset))
                    .isInstanceOf(SocialApiException.class)
                    .hasMessage(entry.getValue());
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void refusesOversizeBeforeAllocation() {
        ObjectProvider<S3Client> provider = mock(ObjectProvider.class);
        var config = new PublisherS3Properties();
        config.setEnabled(true);
        var client = mock(S3Client.class);
        when(provider.getIfAvailable()).thenReturn(client);
        var support = new MediaPublishSupport(null, null, null, new ObjectMapper(), provider, config);
        var asset = new MediaAssetRef("1", "image", "image/jpeg", 0, null, "private-key", null);
        when(client.getObject(any(GetObjectRequest.class)))
                .thenReturn(new ResponseInputStream<>(
                        GetObjectResponse.builder()
                                .contentLength(Long.MAX_VALUE)
                                .build(),
                        new ByteArrayInputStream(new byte[0])));
        assertThatThrownBy(() -> support.ensureBytes(asset)).hasMessage("media_size_limit");
    }

    static byte[] jpeg() {
        try {
            var out = new ByteArrayOutputStream();
            ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "jpeg", out);
            return out.toByteArray();
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
    }

    private static ResponseInputStream<GetObjectResponse> response(byte[] bytes) {
        return new ResponseInputStream<>(
                GetObjectResponse.builder().contentLength((long) bytes.length).build(),
                new ByteArrayInputStream(bytes));
    }

    @Test
    @SuppressWarnings("unchecked")
    void validatesRealS3ContentWithoutFallback() throws Exception {
        ObjectProvider<S3Client> provider = mock(ObjectProvider.class);
        var config = new PublisherS3Properties();
        var support = new MediaPublishSupport(null, null, null, new ObjectMapper(), provider, config);
        byte[] jpeg = jpeg();
        var legacy = new MediaAssetRef("1", "image", "image/jpeg", 0, null, "key", null);
        assertThatThrownBy(() -> support.ensureBytes(legacy))
                .isInstanceOf(SocialApiException.class)
                .hasMessage("media_storage_unconfigured");
        config.setEnabled(true);
        var client = mock(S3Client.class);
        when(provider.getIfAvailable()).thenReturn(client);
        when(client.getObject(any(GetObjectRequest.class)))
                .thenReturn(response(new byte[] {-1, -40, -1, -39}))
                .thenReturn(response(java.util.Arrays.copyOf(jpeg, jpeg.length - 2)))
                .thenReturn(response(jpeg))
                .thenReturn(response(jpeg))
                .thenReturn(response(jpeg));
        for (int i = 0; i < 2; i++)
            assertThatThrownBy(() -> support.ensureBytes(legacy)).hasMessage("media_integrity_failed");
        assertThat(support.ensureBytes(legacy).contentBytes()).containsExactly(jpeg);
        var wrong = new MediaAssetRef("1", "image", "image/jpeg", jpeg.length, "bad", "key", null);
        assertThatThrownBy(() -> support.ensureBytes(wrong)).hasMessage("media_integrity_failed");
        String hash = java.util.HexFormat.of()
                .formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(jpeg));
        var verified = new MediaAssetRef("1", "image", "image/jpeg", jpeg.length, hash, "key", null);
        assertThat(support.ensureBytes(verified).sizeBytes()).isEqualTo(jpeg.length);
    }

    private static PublicationClaim claim(UUID workspaceId, UUID channelId, UUID assetId) {
        return new PublicationClaim(
                UUID.randomUUID(),
                Instant.now(),
                workspaceId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                channelId,
                "vk",
                "idem",
                "-100",
                "hi",
                null,
                1,
                "post",
                "{}",
                false,
                "manual",
                null,
                null,
                null,
                null,
                true,
                null,
                null,
                null,
                "photo",
                "[\"" + assetId + "\"]",
                "Europe/Moscow",
                "Group",
                "[]",
                null,
                "{}");
    }
}
