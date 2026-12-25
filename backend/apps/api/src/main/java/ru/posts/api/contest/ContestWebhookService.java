package ru.posts.api.contest;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.posts.api.channel.WorkspaceTokenVault;
import ru.posts.api.error.ApiException;
import ru.posts.api.error.ProblemCodes;
import ru.posts.api.inbound.ApiTokenResolver;
import ru.posts.contests.ContestEngine;
import ru.posts.contests.ContestOutcome;
import ru.posts.contests.ContestTypes;
import ru.posts.contests.PrizePool;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.ChannelEventSubscriptionEntity;
import ru.posts.persistence.entity.VkContestAttemptEntity;
import ru.posts.persistence.entity.VkContestEntity;
import ru.posts.persistence.repository.ChannelEventSubscriptionRepository;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.VkContestAttemptRepository;
import ru.posts.persistence.repository.VkContestRepository;

@Service
@Profile("!openapi")
public class ContestWebhookService {

    private static final Logger log = LoggerFactory.getLogger(ContestWebhookService.class);

    private final ChannelRepository channelRepository;
    private final ChannelEventSubscriptionRepository subscriptionRepository;
    private final VkContestRepository contestRepository;
    private final VkContestAttemptRepository attemptRepository;
    private final WorkspaceTokenVault tokenVault;
    private final ApiTokenResolver tokenResolver;
    private final ContestVkClient vkClient;
    private final ContestEngine engine = new ContestEngine();

    public ContestWebhookService(
            ChannelRepository channelRepository,
            ChannelEventSubscriptionRepository subscriptionRepository,
            VkContestRepository contestRepository,
            VkContestAttemptRepository attemptRepository,
            WorkspaceTokenVault tokenVault,
            ApiTokenResolver tokenResolver,
            ContestVkClient vkClient) {
        this.channelRepository = channelRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.contestRepository = contestRepository;
        this.attemptRepository = attemptRepository;
        this.tokenVault = tokenVault;
        this.tokenResolver = tokenResolver;
        this.vkClient = vkClient;
    }

    public String confirmationCode(UUID channelId) {
        if (channelRepository.findByIdAndDeletedAtIsNull(channelId).isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "Channel not found");
        }
        ChannelEventSubscriptionEntity sub =
                subscriptionRepository.findByChannelId(channelId).orElse(null);
        String code = sub != null ? sub.getConfirmationCode() : null;
        if (code == null || code.isBlank()) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "Confirmation code not ready");
        }
        return code;
    }

    public void assertSecret(UUID channelId, JsonNode body) {
        ChannelEntity channel = channelRepository
                .findByIdAndDeletedAtIsNull(channelId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "Channel not found"));
        ChannelEventSubscriptionEntity sub =
                subscriptionRepository.findByChannelId(channelId).orElse(null);
        String expected = resolveSecret(channel, sub);
        String provided = body.path("secret").asText(null);
        if (!constantTimeEquals(expected, provided)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, ProblemCodes.UNAUTHORIZED, "Invalid VK callback secret");
        }
        String groupId = body.path("group_id").asText(null);
        if (groupId != null && channel.getExternalId() != null) {
            String expectedGroup = channel.getExternalId().startsWith("-")
                    ? channel.getExternalId().substring(1)
                    : channel.getExternalId();
            if (!expectedGroup.equals(groupId) && !channel.getExternalId().equals(groupId)) {
                throw new ApiException(HttpStatus.UNAUTHORIZED, ProblemCodes.UNAUTHORIZED, "group_id mismatch");
            }
        }
    }

    @Transactional
    public void handleWallReply(UUID channelId, JsonNode body) {
        if (!"wall_reply_new".equals(body.path("type").asText())) {
            return;
        }
        JsonNode object = body.path("object");
        long fromId = object.path("from_id").asLong();
        if (fromId <= 0) {
            return;
        }
        String postId = object.path("post_id").asText(null);
        String commentId = object.path("id").asText(null);
        String text = object.path("text").asText("");
        if (postId == null || postId.isBlank()) {
            return;
        }
        Optional<VkContestEntity> found =
                contestRepository.findFirstByChannelIdAndPostIdAndEnabledTrue(channelId, postId);
        if (found.isEmpty()) {
            found = contestRepository.findByChannelIdAndEnabledTrue(channelId).stream()
                    .filter(c -> postId.equals(c.getPostId()) || wallMatches(c.getPostId(), postId))
                    .findFirst();
        }
        if (found.isEmpty()) {
            return;
        }
        processAttempt(
                found.get().getId(),
                channelId,
                fromId,
                commentId,
                text,
                object.path("owner_id").asLong());
    }

    void processAttempt(UUID contestId, UUID channelId, long vkUserId, String commentId, String text, long ownerId) {
        VkContestEntity contest = contestRepository.findByIdForUpdate(contestId).orElse(null);
        if (contest == null || !contest.isEnabled() || !ContestTypes.isInteractive(contest.getContestType())) {
            return;
        }
        Instant now = Instant.now();
        if (contest.getStartsAt() != null && now.isBefore(contest.getStartsAt())) {
            return;
        }
        if (contest.getEndsAt() != null && now.isAfter(contest.getEndsAt())) {
            return;
        }
        if (commentId != null
                && attemptRepository
                        .findByContestIdAndCommentId(contest.getId(), commentId)
                        .isPresent()) {
            return;
        }
        ChannelEntity channel =
                channelRepository.findByIdAndDeletedAtIsNull(channelId).orElse(null);
        if (channel == null) {
            return;
        }
        String token = tokenResolver.groupToken(channel);
        String rateKey = channel.getId().toString();
        String userKey = Long.toString(vkUserId);

        ContestOutcome outcome;
        String prizeWon = null;
        long used = attemptRepository.countByContestIdAndVkUserId(contest.getId(), userKey);
        if (used >= contest.getMaxAttemptsPerUser()) {
            outcome = ContestOutcome.of("limit_exceeded", "Лимит попыток исчерпан.");
        } else if (contest.isRequireSubscription() && !safeMember(channel.getExternalId(), vkUserId, token, rateKey)) {
            outcome = ContestOutcome.of("not_subscribed", "Чтобы участвовать, подпишитесь на сообщество.");
        } else if (contest.isRequireRepost()
                && !safeRepost(
                        ownerId != 0 ? ownerId : parseOwner(channel),
                        parsePost(contest.getPostId()),
                        vkUserId,
                        token,
                        rateKey)) {
            outcome = ContestOutcome.of("no_repost", "Чтобы участвовать, сделайте репост записи.");
        } else {
            outcome = engine.evaluate(contest.getContestType(), contest.getConfigJson(), text);
            if (outcome.won()) {
                List<Map<String, Object>> prizes = PrizePool.copyOf(contest.getPrizesJson());
                Optional<PrizePool.Award> award = PrizePool.awardNext(prizes);
                if (award.isEmpty()) {
                    outcome = ContestOutcome.of("no_prize_left", "Призы уже закончились.");
                } else {
                    contest.setPrizesJson(prizes);
                    contest.setUpdatedAt(now);
                    contestRepository.save(contest);
                    prizeWon = award.get().title();
                    outcome = ContestOutcome.win(prizeWon, outcome.replyText() + " Приз: " + prizeWon + ".");
                }
            }
        }

        VkContestAttemptEntity attempt = new VkContestAttemptEntity();
        attempt.setContestId(contest.getId());
        attempt.setVkUserId(userKey);
        attempt.setCommentId(commentId);
        attempt.setMoveText(text);
        attempt.setResultStatus(outcome.status());
        attempt.setPrizeWon(prizeWon);
        attempt.setReplyText(outcome.replyText());
        attempt.setCreatedAt(now);
        attemptRepository.save(attempt);

        try {
            long wallOwner = ownerId != 0 ? ownerId : parseOwner(channel);
            Long replyTo = parseLong(commentId);
            vkClient.createComment(
                    wallOwner, parsePost(contest.getPostId()), replyTo, outcome.replyText(), token, rateKey);
        } catch (RuntimeException ex) {
            log.warn("Contest reply failed contestId={} commentId={}: {}", contest.getId(), commentId, ex.toString());
        }
    }

    private boolean safeMember(String groupId, long userId, String token, String rateKey) {
        try {
            return vkClient.isMember(groupId, userId, token, rateKey);
        } catch (RuntimeException ex) {
            log.warn("Contest membership check failed: {}", ex.toString());
            return false;
        }
    }

    private boolean safeRepost(long ownerId, long postId, long userId, String token, String rateKey) {
        try {
            return vkClient.hasReposted(ownerId, postId, userId, token, rateKey);
        } catch (RuntimeException ex) {
            log.warn("Contest repost check failed: {}", ex.toString());
            return false;
        }
    }

    private String resolveSecret(ChannelEntity channel, ChannelEventSubscriptionEntity sub) {
        if (sub != null && sub.getSecretEnc() != null) {
            String unsealed = tokenVault.unseal(channel.getWorkspaceId(), sub.getSecretEnc());
            if (unsealed != null) {
                return unsealed;
            }
        }
        return null;
    }

    static boolean constantTimeEquals(String expected, String provided) {
        if (expected == null || provided == null) {
            return false;
        }
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8), provided.getBytes(StandardCharsets.UTF_8));
    }

    private static boolean wallMatches(String stored, String postId) {
        return stored != null && (stored.equals(postId) || stored.endsWith("_" + postId));
    }

    private static long parseOwner(ChannelEntity channel) {
        try {
            long id = Long.parseLong(channel.getExternalId().replace("-", ""));
            return channel.getExternalId().startsWith("-") || "group".equals(channel.getType()) ? -id : id;
        } catch (RuntimeException ex) {
            return 0L;
        }
    }

    private static long parsePost(String postId) {
        try {
            return Long.parseLong(postId);
        } catch (RuntimeException ex) {
            return 0L;
        }
    }

    private static Long parseLong(String value) {
        try {
            return value == null ? null : Long.parseLong(value);
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
