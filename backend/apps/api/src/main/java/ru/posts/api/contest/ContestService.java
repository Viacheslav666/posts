package ru.posts.api.contest;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.posts.api.error.ApiException;
import ru.posts.api.error.ProblemCodes;
import ru.posts.api.inbound.ApiTokenResolver;
import ru.posts.api.web.dto.contest.ContestDtos;
import ru.posts.api.workspace.WorkspaceAccessService;
import ru.posts.contests.ContestCatalog;
import ru.posts.contests.ContestTypes;
import ru.posts.contests.PrizePool;
import ru.posts.contests.VkPostUrl;
import ru.posts.contests.WinnerPicker;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.VkContestAttemptEntity;
import ru.posts.persistence.entity.VkContestEntity;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.VkContestAttemptRepository;
import ru.posts.persistence.repository.VkContestRepository;
import ru.posts.social.inbound.subscription.EventSubscriptionService;

@Service
@Profile("!openapi")
public class ContestService {

    private final WorkspaceAccessService access;
    private final VkContestRepository contestRepository;
    private final VkContestAttemptRepository attemptRepository;
    private final ChannelRepository channelRepository;
    private final EventSubscriptionService eventSubscriptionService;
    private final ContestVkClient vkClient;
    private final ApiTokenResolver tokenResolver;

    public ContestService(
            WorkspaceAccessService access,
            VkContestRepository contestRepository,
            VkContestAttemptRepository attemptRepository,
            ChannelRepository channelRepository,
            EventSubscriptionService eventSubscriptionService,
            ContestVkClient vkClient,
            ApiTokenResolver tokenResolver) {
        this.access = access;
        this.contestRepository = contestRepository;
        this.attemptRepository = attemptRepository;
        this.channelRepository = channelRepository;
        this.eventSubscriptionService = eventSubscriptionService;
        this.vkClient = vkClient;
        this.tokenResolver = tokenResolver;
    }

    @Transactional(readOnly = true)
    public ContestDtos.ContestCatalog catalog(UUID userId, UUID workspaceId) {
        access.requirePermission(workspaceId, userId, "automations.view");
        Map<String, Object> snapshot = ContestCatalog.snapshot();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> current = (List<Map<String, Object>>) snapshot.get("current");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> mechanics = (List<Map<String, Object>>) snapshot.get("mechanics");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> themes = (List<Map<String, Object>>) snapshot.get("themes");
        return new ContestDtos.ContestCatalog(String.valueOf(snapshot.get("subtitle")), current, mechanics, themes);
    }

    @Transactional(readOnly = true)
    public ContestDtos.ContestList list(UUID userId, UUID workspaceId) {
        access.requirePermission(workspaceId, userId, "automations.view");
        List<ContestDtos.Contest> items = contestRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId).stream()
                .map(this::toDto)
                .toList();
        return new ContestDtos.ContestList(items);
    }

    @Transactional
    public ContestDtos.Contest create(UUID userId, ContestDtos.ContestCreate request) {
        access.requirePermission(request.workspaceId(), userId, "automations.manage");
        if (!ContestTypes.isKnown(request.contestType())) {
            throw validation("Unknown contest type");
        }
        ChannelEntity channel = requireVkChannel(request.workspaceId(), request.channelId());
        VkContestEntity entity = new VkContestEntity();
        entity.setWorkspaceId(request.workspaceId());
        entity.setChannelId(channel.getId());
        entity.setContestType(request.contestType());
        entity.setThemePreset(blankToNull(request.themePreset()));
        entity.setTitle(request.title().trim());
        entity.setPostId(normalizePostId(request.postId()));
        entity.setEnabled(request.enabled() == null || request.enabled());
        Map<String, Object> config =
                request.config() == null || request.config().isEmpty()
                        ? ContestCatalog.defaultConfig(request.contestType(), request.themePreset())
                        : new LinkedHashMap<>(request.config());
        entity.setConfigJson(config);
        entity.setPrizesJson(
                request.prizes() == null || request.prizes().isEmpty()
                        ? PrizePool.copyOf(ContestCatalog.defaultPrizes(request.themePreset()))
                        : normalizePrizes(request.prizes()));
        entity.setMaxAttemptsPerUser(request.maxAttemptsPerUser() == null ? 1 : request.maxAttemptsPerUser());
        entity.setRequireSubscription(Boolean.TRUE.equals(request.requireSubscription()));
        entity.setRequireRepost(Boolean.TRUE.equals(request.requireRepost()));
        entity.setStartsAt(request.startsAt());
        entity.setEndsAt(request.endsAt());
        Instant now = Instant.now();
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        contestRepository.save(entity);
        if (ContestTypes.isInteractive(entity.getContestType()) && entity.isEnabled()) {
            eventSubscriptionService.ensure(channel.getId(), "contests", List.of("wall_reply_new"));
        }
        return toDto(entity);
    }

    @Transactional
    public ContestDtos.Contest patch(UUID userId, UUID contestId, ContestDtos.ContestPatch request) {
        VkContestEntity entity = requireContest(contestId);
        access.requirePermission(entity.getWorkspaceId(), userId, "automations.manage");
        if (request.title() != null && !request.title().isBlank()) {
            entity.setTitle(request.title().trim());
        }
        if (request.postId() != null) {
            entity.setPostId(normalizePostId(request.postId()));
        }
        if (request.enabled() != null) {
            entity.setEnabled(request.enabled());
        }
        if (request.config() != null) {
            entity.setConfigJson(new LinkedHashMap<>(request.config()));
        }
        if (request.prizes() != null) {
            entity.setPrizesJson(normalizePrizes(request.prizes()));
        }
        if (request.maxAttemptsPerUser() != null) {
            entity.setMaxAttemptsPerUser(request.maxAttemptsPerUser());
        }
        if (request.requireSubscription() != null) {
            entity.setRequireSubscription(request.requireSubscription());
        }
        if (request.requireRepost() != null) {
            entity.setRequireRepost(request.requireRepost());
        }
        if (request.startsAt() != null) {
            entity.setStartsAt(request.startsAt());
        }
        if (request.endsAt() != null) {
            entity.setEndsAt(request.endsAt());
        }
        if (request.themePreset() != null) {
            entity.setThemePreset(blankToNull(request.themePreset()));
        }
        entity.setUpdatedAt(Instant.now());
        contestRepository.save(entity);
        if (ContestTypes.isInteractive(entity.getContestType()) && entity.isEnabled()) {
            eventSubscriptionService.ensure(entity.getChannelId(), "contests", List.of("wall_reply_new"));
        }
        return toDto(entity);
    }

    @Transactional
    public void delete(UUID userId, UUID contestId) {
        VkContestEntity entity = requireContest(contestId);
        access.requirePermission(entity.getWorkspaceId(), userId, "automations.manage");
        contestRepository.delete(entity);
    }

    @Transactional(readOnly = true)
    public ContestDtos.ContestAttemptList attempts(UUID userId, UUID contestId) {
        VkContestEntity entity = requireContest(contestId);
        access.requirePermission(entity.getWorkspaceId(), userId, "automations.view");
        List<ContestDtos.ContestAttempt> items =
                attemptRepository.findByContestIdOrderByCreatedAtDesc(contestId).stream()
                        .map(this::toAttempt)
                        .toList();
        return new ContestDtos.ContestAttemptList(items);
    }

    @Transactional(readOnly = true)
    public ContestDtos.ContestPickWinnerResponse pickWinner(UUID userId, ContestDtos.ContestPickWinnerRequest request) {
        access.requirePermission(request.workspaceId(), userId, "automations.manage");
        VkPostUrl post;
        try {
            post = VkPostUrl.parse(request.postUrl());
        } catch (IllegalArgumentException ex) {
            throw validation(ex.getMessage());
        }
        ChannelEntity channel = resolveChannel(request.workspaceId(), request.channelId(), post.ownerId());
        String token = tokenResolver.groupToken(channel);
        String rateKey = channel.getId().toString();
        boolean requireLike = request.requireLike() == null || request.requireLike();
        boolean requireRepost = Boolean.TRUE.equals(request.requireRepost());
        boolean requireComment = Boolean.TRUE.equals(request.requireComment());
        boolean requireMember = request.requireMember() == null || request.requireMember();
        int winnerCount = request.winnerCount() == null ? 1 : request.winnerCount();

        Set<Long> eligible = null;
        if (requireLike) {
            eligible = intersect(eligible, vkClient.likes(post.ownerId(), post.postId(), token, rateKey));
        }
        if (requireRepost) {
            eligible = intersect(eligible, vkClient.reposts(post.ownerId(), post.postId(), token, rateKey));
        }
        if (requireComment) {
            eligible = intersect(eligible, vkClient.commentAuthors(post.ownerId(), post.postId(), token, rateKey));
        }
        if (requireMember) {
            eligible = intersect(eligible, vkClient.members(channel.getExternalId(), token, rateKey));
        }
        if (eligible == null) {
            eligible = new LinkedHashSet<>(vkClient.commentAuthors(post.ownerId(), post.postId(), token, rateKey));
        }
        List<Long> participants = new ArrayList<>(eligible);
        Map<String, Object> filters = new LinkedHashMap<>();
        filters.put("requireLike", requireLike);
        filters.put("requireRepost", requireRepost);
        filters.put("requireComment", requireComment);
        filters.put("requireMember", requireMember);
        Instant pickedAt = Instant.now();
        String nonce = pickedAt.toString();
        String seedMaterial =
                WinnerPicker.seedMaterial(post.wallKey(), participants, winnerCount, filters.toString(), nonce);
        WinnerPicker.Result picked = WinnerPicker.pick(participants, winnerCount, seedMaterial);
        ContestDtos.ContestPickProtocol protocol =
                new ContestDtos.ContestPickProtocol(picked.seed(), seedMaterial, picked.eligible(), filters, pickedAt);
        return new ContestDtos.ContestPickWinnerResponse(
                request.postUrl(), post.ownerId(), post.postId(), picked.winners(), picked.eligibleCount(), protocol);
    }

    VkContestEntity requireContest(UUID contestId) {
        return contestRepository
                .findById(contestId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "Contest not found"));
    }

    ContestDtos.Contest toDto(VkContestEntity entity) {
        List<VkContestAttemptEntity> attempts = attemptRepository.findByContestIdOrderByCreatedAtDesc(entity.getId());
        long participants = attempts.stream()
                .map(VkContestAttemptEntity::getVkUserId)
                .distinct()
                .count();
        int prizesLeft = PrizePool.remainingTotal(entity.getPrizesJson());
        List<ContestDtos.ContestWinner> winners =
                attemptRepository.findByContestIdAndPrizeWonIsNotNullOrderByCreatedAtAsc(entity.getId()).stream()
                        .map(a -> new ContestDtos.ContestWinner(a.getVkUserId(), a.getPrizeWon(), a.getCreatedAt()))
                        .toList();
        return new ContestDtos.Contest(
                entity.getId(),
                entity.getWorkspaceId(),
                entity.getChannelId(),
                entity.getContestType(),
                entity.getThemePreset(),
                entity.getTitle(),
                entity.getPostId(),
                entity.isEnabled(),
                entity.getConfigJson(),
                entity.getPrizesJson(),
                entity.getMaxAttemptsPerUser(),
                entity.isRequireSubscription(),
                entity.isRequireRepost(),
                entity.getStartsAt(),
                entity.getEndsAt(),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                new ContestDtos.ContestStats(participants, attempts.size(), prizesLeft),
                winners);
    }

    private ContestDtos.ContestAttempt toAttempt(VkContestAttemptEntity entity) {
        return new ContestDtos.ContestAttempt(
                entity.getId(),
                entity.getContestId(),
                entity.getVkUserId(),
                entity.getCommentId(),
                entity.getMoveText(),
                entity.getResultStatus(),
                entity.getPrizeWon(),
                entity.getReplyText(),
                entity.getCreatedAt());
    }

    private ChannelEntity requireVkChannel(UUID workspaceId, UUID channelId) {
        ChannelEntity channel = channelRepository
                .findByIdAndDeletedAtIsNull(channelId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "Channel not found"));
        if (!workspaceId.equals(channel.getWorkspaceId())) {
            throw new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "Channel not found");
        }
        if (!"vk".equalsIgnoreCase(channel.getNetwork())) {
            throw validation("Contests require a VK channel");
        }
        return channel;
    }

    private ChannelEntity resolveChannel(UUID workspaceId, UUID channelId, long ownerId) {
        if (channelId != null) {
            return requireVkChannel(workspaceId, channelId);
        }
        String external = Long.toString(ownerId);
        String abs = Long.toString(Math.abs(ownerId));
        return channelRepository.findByWorkspaceIdAndDeletedAtIsNull(workspaceId).stream()
                .filter(ch -> "vk".equalsIgnoreCase(ch.getNetwork()))
                .filter(ch -> external.equals(ch.getExternalId())
                        || abs.equals(ch.getExternalId())
                        || ("-" + abs).equals(ch.getExternalId()))
                .findFirst()
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "VK channel for this post was not found"));
    }

    static List<Map<String, Object>> normalizePrizes(List<Map<String, Object>> prizes) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> prize : prizes) {
            Map<String, Object> copy = new LinkedHashMap<>(prize);
            int remaining = PrizePool.remainingOf(copy);
            if (!copy.containsKey("remaining")) {
                copy.put("remaining", remaining);
            }
            if (!copy.containsKey("count")) {
                copy.put("count", remaining);
            }
            out.add(copy);
        }
        return out;
    }

    static String normalizePostId(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim();
        try {
            return Long.toString(VkPostUrl.parse(value).postId());
        } catch (IllegalArgumentException ignored) {
            if (value.matches("\\d+")) {
                return value;
            }
            int underscore = value.lastIndexOf('_');
            if (underscore >= 0 && underscore < value.length() - 1) {
                return value.substring(underscore + 1);
            }
            return value;
        }
    }

    private static Set<Long> intersect(Set<Long> current, List<Long> next) {
        Set<Long> incoming = new LinkedHashSet<>(next);
        if (current == null) {
            return incoming;
        }
        current.retainAll(incoming);
        return current;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static ApiException validation(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, message);
    }
}
