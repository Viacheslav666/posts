package ru.posts.publisher.channel;

import java.sql.Array;
import java.sql.SQLException;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ru.posts.security.crypto.TokenCryptoService;
import ru.posts.security.oauth.VkIdUserTokenRefresher;
import ru.posts.social.api.AccessTokenKind;
import ru.posts.social.api.ChannelContext;
import ru.posts.social.api.ModerationTarget;
import ru.posts.social.api.Network;

/**
 * Resolves decrypted bot/access tokens and Telegram {@code thread_id} for publisher calls (ADR-0006).
 *
 * <p>Default {@link #context(UUID, UUID, String, Network)} prefers {@code channels.bot_token_enc}
 * (custom bot), then {@code social_accounts.access_token_enc}, then the configured fallback.
 *
 * <p>BE-33 moderation uses {@link #context(UUID, UUID, String, Network, AccessTokenKind)} so VK
 * user-token actions prefer the linked social account token.
 */
@Component
public class ChannelAccessResolver {

    private final JdbcClient jdbcClient;
    private final TokenCryptoService crypto;
    private final String fallbackToken;
    private final VkIdUserTokenRefresher vkTokenRefresher;

    @Autowired
    public ChannelAccessResolver(
            JdbcClient jdbcClient,
            TokenCryptoService crypto,
            @Value("${posts.publisher.fallback-bot-token:emulator-token}") String fallbackToken,
            ObjectProvider<VkIdUserTokenRefresher> vkTokenRefresher) {
        this(jdbcClient, crypto, fallbackToken, vkTokenRefresher == null ? null : vkTokenRefresher.getIfAvailable());
    }

    ChannelAccessResolver(
            JdbcClient jdbcClient, TokenCryptoService crypto, String fallbackToken, VkIdUserTokenRefresher refresher) {
        this.jdbcClient = jdbcClient;
        this.crypto = crypto;
        this.fallbackToken = fallbackToken == null || fallbackToken.isBlank() ? "emulator-token" : fallbackToken;
        this.vkTokenRefresher = refresher;
    }

    /** BOT preference (publish / scheduled_actions) — existing behavior. */
    public ChannelContext context(UUID workspaceId, UUID channelId, String externalId, Network network) {
        return context(workspaceId, channelId, externalId, network, AccessTokenKind.BOT);
    }

    /**
     * Resolves a token for the given {@link AccessTokenKind}:
     *
     * <ul>
     *   <li>{@link AccessTokenKind#USER} — prefer {@code social_accounts.access_token_enc}, else bot,
     *       else fallback
     *   <li>{@link AccessTokenKind#COMMUNITY} / {@link AccessTokenKind#BOT} — prefer {@code
     *       channels.bot_token_enc}, else social_accounts, else fallback
     * </ul>
     */
    public ChannelContext context(
            UUID workspaceId, UUID channelId, String externalId, Network network, AccessTokenKind kind) {
        AccessRow row = load(channelId);
        ResolvedToken resolved = unsealPreferring(row, kind == null ? AccessTokenKind.BOT : kind);
        String threadId =
                row == null || row.threadId() == null || row.threadId().isBlank() ? null : row.threadId();
        String resolvedExternal = externalId;
        if ((resolvedExternal == null || resolvedExternal.isBlank()) && row != null) {
            resolvedExternal = row.externalId();
        }
        Set<String> scopes = row == null ? Set.of() : row.grantedScopes();
        Integer tokenVersion = row == null ? null : row.tokenVersion();
        if (resolved.rotated()) {
            scopes = resolved.scopes();
            tokenVersion = resolved.tokenVersion();
        }
        return new ChannelContext(
                workspaceId,
                channelId,
                resolvedExternal,
                resolved.token(),
                network,
                threadId,
                row == null ? null : row.channelType(),
                row == null ? null : row.channelStatus(),
                row == null ? null : row.socialAccountId(),
                scopes,
                tokenVersion);
    }

    public record PublishGate(
            UUID socialAccountId,
            boolean publishingPaused,
            boolean scopesConfirmed,
            boolean refreshUncertain,
            String connectionState,
            Set<String> lostScopes) {}

    /** Account-level publish gate. Does not refresh the token. */
    public PublishGate publishGate(UUID channelId) {
        AccessRow row = channelId == null ? null : load(channelId);
        if (row == null || row.socialAccountId() == null) {
            return new PublishGate(null, false, false, false, "ACTIVE", Set.of());
        }
        return jdbcClient
                .sql(
                        """
                        SELECT publishing_paused, scopes_confirmed, refresh_uncertain, connection_state, lost_scopes
                        FROM social_accounts
                        WHERE id = :id
                        """)
                .param("id", row.socialAccountId())
                .query((rs, rowNum) -> new PublishGate(
                        row.socialAccountId(),
                        rs.getBoolean("publishing_paused"),
                        rs.getBoolean("scopes_confirmed"),
                        rs.getBoolean("refresh_uncertain"),
                        rs.getString("connection_state"),
                        readScopes(rs.getArray("lost_scopes"))))
                .optional()
                .orElse(new PublishGate(row.socialAccountId(), false, false, false, "ACTIVE", Set.of()));
    }

    /**
     * Social-account id used as the VK rate-limit key. Does not unseal or refresh the token.
     * Falls back to the channel id when the channel has no user account.
     */
    public String rateLimitKey(UUID channelId) {
        AccessRow row = channelId == null ? null : load(channelId);
        if (row != null && row.socialAccountId() != null) {
            return row.socialAccountId().toString();
        }
        return channelId == null ? "vk-unscoped" : channelId.toString();
    }

    /**
     * Maps a remote-action kind (+ optional target) to the credential preference for that network.
     *
     * <ul>
     *   <li>VK {@code publish_suggested}, {@code delete_post}, wall/photo/video/market comment
     *       delete/restore, ban/unban → {@link AccessTokenKind#USER}
     *   <li>VK board comments / {@code reply_comment} → USER preferred (falls back to community bot)
     *   <li>VK {@code notify_author} → {@link AccessTokenKind#COMMUNITY}
     *   <li>TG / Max → {@link AccessTokenKind#BOT}
     * </ul>
     */
    public static AccessTokenKind tokenKindFor(String network, String kind, ModerationTarget target) {
        String net = network == null ? "" : network.trim().toLowerCase(Locale.ROOT);
        if (!"vk".equals(net)) {
            return AccessTokenKind.BOT;
        }
        String action = kind == null ? "" : kind.trim().toLowerCase(Locale.ROOT);
        return switch (action) {
            case "notify_author" -> AccessTokenKind.COMMUNITY;
            case "reply_comment" -> AccessTokenKind.USER;
            case "delete_comment", "restore_comment" -> AccessTokenKind.USER;
            case "publish_suggested", "delete_post", "ban_user", "unban_user" -> AccessTokenKind.USER;
            default -> AccessTokenKind.USER;
        };
    }

    public boolean sameGrant(ChannelContext context) {
        AccessRow row = load(context.channelId());
        return row != null
                && context.socialAccountId() != null
                && context.socialAccountId().equals(row.socialAccountId())
                && context.tokenVersion() != null
                && context.tokenVersion().equals(row.tokenVersion())
                && context.externalId() != null
                && context.externalId().equals(row.externalId())
                && context.accessToken() != null
                && context.accessToken().equals(unseal(row.dekEnc(), row.accessTokenEnc()));
    }

    protected AccessRow load(UUID channelId) {
        return jdbcClient
                .sql(
                        """
                        SELECT c.thread_id,
                               c.external_id,
                               c.type,
                               c.status,
                               c.bot_token_enc,
                               sa.id AS social_account_id,
                               sa.scopes AS granted_scopes,
                               sa.token_version,
                               sa.access_token_enc,
                               wdk.dek_enc
                        FROM channels c
                        LEFT JOIN social_accounts sa ON sa.id = c.social_account_id
                        LEFT JOIN workspace_data_keys wdk ON wdk.workspace_id = c.workspace_id
                        WHERE c.id = :channelId
                        """)
                .param("channelId", channelId)
                .query((rs, rowNum) -> new AccessRow(
                        rs.getString("thread_id"),
                        rs.getString("external_id"),
                        rs.getBytes("bot_token_enc"),
                        (UUID) rs.getObject("social_account_id"),
                        rs.getBytes("access_token_enc"),
                        rs.getBytes("dek_enc"),
                        rs.getString("type"),
                        rs.getString("status"),
                        readScopes(rs.getArray("granted_scopes")),
                        readTokenVersion(rs)))
                .optional()
                .orElse(null);
    }

    private ResolvedToken unsealPreferring(AccessRow row, AccessTokenKind kind) {
        if (row == null) {
            return ResolvedToken.kept(fallbackToken);
        }
        if (kind == AccessTokenKind.USER) {
            ResolvedToken account = accountToken(row);
            if (account.token() != null && !account.token().isBlank()) {
                return account;
            }
            String bot = unseal(row.dekEnc(), row.botTokenEnc());
            if (bot != null && !bot.isBlank()) {
                return ResolvedToken.kept(bot);
            }
            return ResolvedToken.kept(fallbackToken);
        }
        // COMMUNITY / BOT — prefer channel bot token
        String custom = unseal(row.dekEnc(), row.botTokenEnc());
        if (custom != null && !custom.isBlank()) {
            return ResolvedToken.kept(custom);
        }
        ResolvedToken account = accountToken(row);
        if (account.token() != null && !account.token().isBlank()) {
            return account;
        }
        return ResolvedToken.kept(fallbackToken);
    }

    private ResolvedToken accountToken(AccessRow row) {
        if (vkTokenRefresher != null && row.socialAccountId() != null) {
            Optional<VkIdUserTokenRefresher.RefreshedAccess> refreshed =
                    vkTokenRefresher.refreshedAccess(row.socialAccountId());
            if (refreshed.isPresent()) {
                VkIdUserTokenRefresher.RefreshedAccess access = refreshed.get();
                if (access.rotated()) {
                    return ResolvedToken.rotated(access.accessToken(), access.scopes(), access.tokenVersion());
                }
                return ResolvedToken.kept(access.accessToken());
            }
        }
        return ResolvedToken.kept(unseal(row.dekEnc(), row.accessTokenEnc()));
    }

    /**
     * Token chosen for the call. Scopes and token version replace the pre-refresh row only when a refresh ran.
     */
    private record ResolvedToken(String token, boolean rotated, Set<String> scopes, Integer tokenVersion) {
        private static ResolvedToken kept(String token) {
            return new ResolvedToken(token, false, Set.of(), null);
        }

        private static ResolvedToken rotated(String token, Set<String> scopes, int tokenVersion) {
            return new ResolvedToken(token, true, scopes == null ? Set.of() : Set.copyOf(scopes), tokenVersion);
        }
    }

    private String unseal(byte[] dekEnc, byte[] blob) {
        if (blob == null || blob.length == 0) {
            return null;
        }
        if (blob.length == 1 && blob[0] == 0) {
            return null;
        }
        if (dekEnc == null || dekEnc.length == 0) {
            return null;
        }
        try {
            byte[] dek = crypto.unwrapDek(dekEnc);
            return crypto.unseal(dek, blob);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static Integer readTokenVersion(java.sql.ResultSet rs) throws SQLException {
        int version = rs.getInt("token_version");
        return rs.wasNull() ? null : version;
    }

    private static Set<String> readScopes(Array sqlArray) {
        if (sqlArray == null) {
            return Set.of();
        }
        try {
            Object raw = sqlArray.getArray();
            if (!(raw instanceof Object[] values)) {
                return Set.of();
            }
            Set<String> scopes = new LinkedHashSet<>();
            for (Object value : values) {
                if (value != null && !value.toString().isBlank()) {
                    scopes.add(value.toString());
                }
            }
            return Set.copyOf(scopes);
        } catch (SQLException ex) {
            return Set.of();
        }
    }

    @SuppressWarnings("ArrayRecordComponent")
    record AccessRow(
            String threadId,
            String externalId,
            byte[] botTokenEnc,
            UUID socialAccountId,
            byte[] accessTokenEnc,
            byte[] dekEnc,
            String channelType,
            String channelStatus,
            Set<String> grantedScopes,
            Integer tokenVersion) {

        AccessRow {
            grantedScopes = grantedScopes == null ? Set.of() : Set.copyOf(grantedScopes);
        }

        AccessRow(
                String threadId,
                String externalId,
                byte[] botTokenEnc,
                UUID socialAccountId,
                byte[] accessTokenEnc,
                byte[] dekEnc) {
            this(
                    threadId,
                    externalId,
                    botTokenEnc,
                    socialAccountId,
                    accessTokenEnc,
                    dekEnc,
                    null,
                    null,
                    Set.of(),
                    null);
        }

        AccessRow(
                String threadId,
                String externalId,
                byte[] botTokenEnc,
                UUID socialAccountId,
                byte[] accessTokenEnc,
                byte[] dekEnc,
                String channelType,
                String channelStatus) {
            this(
                    threadId,
                    externalId,
                    botTokenEnc,
                    socialAccountId,
                    accessTokenEnc,
                    dekEnc,
                    channelType,
                    channelStatus,
                    Set.of(),
                    null);
        }
    }
}
