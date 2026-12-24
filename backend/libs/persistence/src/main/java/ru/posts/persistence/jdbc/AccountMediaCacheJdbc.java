package ru.posts.persistence.jdbc;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import ru.posts.common.uuid.UuidV7;

/** Cache of media uploaded once per social account and reused across that account's channels. */
public class AccountMediaCacheJdbc {

    public record CachedMedia(String remoteRef, String remoteKind, Instant expiresAt) {}

    private final JdbcClient jdbcClient;

    public AccountMediaCacheJdbc(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Transactional(readOnly = true)
    public Optional<CachedMedia> find(UUID socialAccountId, UUID mediaAssetId) {
        if (socialAccountId == null || mediaAssetId == null) {
            return Optional.empty();
        }
        return jdbcClient
                .sql(
                        """
                        SELECT remote_ref, remote_kind, expires_at
                        FROM account_media_cache
                        WHERE social_account_id = :socialAccountId
                          AND media_asset_id = :mediaAssetId
                          AND (expires_at IS NULL OR expires_at > now())
                        """)
                .param("socialAccountId", socialAccountId)
                .param("mediaAssetId", mediaAssetId)
                .query((rs, rowNum) -> {
                    Timestamp expires = rs.getTimestamp("expires_at");
                    return new CachedMedia(
                            rs.getString("remote_ref"),
                            rs.getString("remote_kind"),
                            expires == null ? null : expires.toInstant());
                })
                .optional();
    }

    @Transactional
    public void upsert(
            UUID socialAccountId, UUID mediaAssetId, String remoteRef, String remoteKind, Instant expiresAt) {
        if (socialAccountId == null || mediaAssetId == null || remoteRef == null || remoteRef.isBlank()) {
            return;
        }
        jdbcClient
                .sql(
                        """
                        INSERT INTO account_media_cache (
                            id, social_account_id, media_asset_id, remote_ref, remote_kind, expires_at, created_at, updated_at)
                        VALUES (
                            :id, :socialAccountId, :mediaAssetId, :remoteRef, :remoteKind, :expiresAt, now(), now())
                        ON CONFLICT (social_account_id, media_asset_id) DO UPDATE
                        SET remote_ref = EXCLUDED.remote_ref,
                            remote_kind = EXCLUDED.remote_kind,
                            expires_at = EXCLUDED.expires_at,
                            updated_at = now()
                        """)
                .param("id", UuidV7.generate())
                .param("socialAccountId", socialAccountId)
                .param("mediaAssetId", mediaAssetId)
                .param("remoteRef", remoteRef)
                .param("remoteKind", remoteKind == null ? "other" : remoteKind)
                .param("expiresAt", expiresAt == null ? null : Timestamp.from(expiresAt))
                .update();
    }

    @Transactional
    public void delete(UUID socialAccountId, UUID mediaAssetId) {
        if (socialAccountId == null || mediaAssetId == null) {
            return;
        }
        jdbcClient
                .sql(
                        """
                        DELETE FROM account_media_cache
                        WHERE social_account_id = :socialAccountId
                          AND media_asset_id = :mediaAssetId
                        """)
                .param("socialAccountId", socialAccountId)
                .param("mediaAssetId", mediaAssetId)
                .update();
    }
}
