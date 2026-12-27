package ru.posts.api.tools;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.posts.api.error.ApiException;
import ru.posts.api.error.ProblemCodes;
import ru.posts.api.web.dto.tools.VkToolsDtos;
import ru.posts.api.workspace.WorkspaceAccessService;
import ru.posts.common.uuid.UuidV7;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.VkToolJobEntity;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.VkToolJobRepository;

@Service
@Profile("!openapi")
public class VkToolsServiceImpl implements VkToolsService {

    static final List<String> OPEN_STATUSES = List.of("queued", "running", "paused_rate_limit", "paused_captcha");

    private static final Logger log = LoggerFactory.getLogger(VkToolsServiceImpl.class);

    /** Protective cap while paging {@code groups.get} for export. */
    static final int GROUPS_EXPORT_FETCH_CAP = 10_000;

    static final long GROUPS_EXPORT_PAGE_DELAY_MS = 350L;
    static final int GROUPS_EXPORT_MAX_ATTEMPTS = 4;
    static final int GROUPS_GET_BY_ID_BATCH = 500;
    static final String GROUPS_EXPORT_FIELDS = "members_count,screen_name";

    private final WorkspaceAccessService access;
    private final ChannelRepository channelRepository;
    private final VkToolJobRepository jobRepository;
    private final VkToolsTokenResolver tokens;
    private final VkToolsVkClient vk;
    private final VkToolsProperties properties;
    private final LongConsumer sleeper;

    @Autowired
    public VkToolsServiceImpl(
            WorkspaceAccessService access,
            ChannelRepository channelRepository,
            VkToolJobRepository jobRepository,
            VkToolsTokenResolver tokens,
            VkToolsVkClient vk,
            VkToolsProperties properties) {
        this(access, channelRepository, jobRepository, tokens, vk, properties, VkToolsServiceImpl::sleepQuietly);
    }

    VkToolsServiceImpl(
            WorkspaceAccessService access,
            ChannelRepository channelRepository,
            VkToolJobRepository jobRepository,
            VkToolsTokenResolver tokens,
            VkToolsVkClient vk,
            VkToolsProperties properties,
            LongConsumer sleeper) {
        this.access = access;
        this.channelRepository = channelRepository;
        this.jobRepository = jobRepository;
        this.tokens = tokens;
        this.vk = vk;
        this.properties = properties;
        this.sleeper = sleeper == null ? VkToolsServiceImpl::sleepQuietly : sleeper;
    }

    @Override
    public VkToolsDtos.ResolveResponse resolve(UUID userId, UUID workspaceId, VkToolsDtos.ResolveRequest request) {
        access.requirePermission(workspaceId, userId, "channels.view");
        VkToolsTokenResolver.Token token = tokens.requireWorkspaceToken(workspaceId);
        VkScreenNameParser.Parsed parsed = VkScreenNameParser.parse(request.query());
        if (parsed.screenName().isBlank() && parsed.numericId() == null) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "Укажите ссылку, имя или id");
        }
        try {
            if (parsed.numericId() != null) {
                return describeId(token, request.query(), parsed.numericId());
            }
            JsonNode resolved = vk.call(
                    token.accessToken(),
                    token.rateKey(),
                    "utils.resolveScreenName",
                    Map.of("screen_name", parsed.screenName()));
            if (resolved == null || resolved.isMissingNode() || resolved.isEmpty() || !resolved.has("object_id")) {
                throw new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "Объект VK не найден");
            }
            String type = resolved.path("type").asText("user");
            long objectId = resolved.path("object_id").asLong();
            long signed = isGroupType(type) ? -Math.abs(objectId) : objectId;
            return describeId(token, request.query(), signed);
        } catch (VkToolsVkException ex) {
            throw wrapVk(ex);
        }
    }

    @Override
    public VkToolsDtos.PreviewResponse previewWall(UUID userId, UUID channelId, VkToolsDtos.ScanFilters filters) {
        ChannelEntity channel = requireView(userId, channelId);
        VkToolsLimits.validate("wall_delete", filters);
        try {
            return previewItems(scanWall(channel, tokens.requireChannelToken(channel), toMap(filters)));
        } catch (VkToolsVkException ex) {
            throw wrapVk(ex);
        }
    }

    @Override
    public VkToolsDtos.Job startWallDelete(UUID userId, UUID channelId, VkToolsDtos.DeleteRequest request) {
        requireManage(userId, channelId);
        return startJob(userId, channelId, "wall_delete", request, previewWall(userId, channelId, request.filters()));
    }

    @Override
    public VkToolsDtos.AlbumList photoAlbums(UUID userId, UUID channelId) {
        ChannelEntity channel = requireView(userId, channelId);
        VkToolsTokenResolver.Token token = tokens.requireChannelToken(channel);
        List<VkToolsDtos.Album> items = new ArrayList<>();
        items.add(new VkToolsDtos.Album("wall", "Фотографии со стены", 0));
        items.add(new VkToolsDtos.Album("profile", "Фотографии профиля", 0));
        items.add(new VkToolsDtos.Album("saved", "Сохранённые фотографии", 0));
        try {
            JsonNode response = vk.call(
                    token.accessToken(),
                    token.rateKey(),
                    "photos.getAlbums",
                    Map.of("owner_id", ownerId(channel), "need_system", "0"));
            JsonNode albums = itemsNode(response);
            if (albums.isArray()) {
                for (JsonNode album : albums) {
                    items.add(new VkToolsDtos.Album(
                            album.path("id").asText(),
                            album.path("title").asText("Альбом"),
                            album.path("size").asInt(0)));
                }
            }
        } catch (VkToolsVkException ex) {
            throw wrapVk(ex);
        }
        return new VkToolsDtos.AlbumList(items);
    }

    @Override
    public VkToolsDtos.PreviewResponse previewPhotos(UUID userId, UUID channelId, VkToolsDtos.ScanFilters filters) {
        ChannelEntity channel = requireView(userId, channelId);
        VkToolsLimits.validate("photos_delete", filters);
        try {
            return previewItems(scanPhotos(channel, tokens.requireChannelToken(channel), toMap(filters)));
        } catch (VkToolsVkException ex) {
            throw wrapVk(ex);
        }
    }

    @Override
    public VkToolsDtos.Job startPhotosDelete(UUID userId, UUID channelId, VkToolsDtos.DeleteRequest request) {
        requireManage(userId, channelId);
        return startJob(
                userId, channelId, "photos_delete", request, previewPhotos(userId, channelId, request.filters()));
    }

    @Override
    public VkToolsDtos.PreviewResponse previewVideos(UUID userId, UUID channelId, VkToolsDtos.ScanFilters filters) {
        ChannelEntity channel = requireView(userId, channelId);
        VkToolsLimits.validate("videos_delete", filters);
        try {
            return previewItems(scanVideos(channel, tokens.requireChannelToken(channel), toMap(filters)));
        } catch (VkToolsVkException ex) {
            throw wrapVk(ex);
        }
    }

    @Override
    public VkToolsDtos.Job startVideosDelete(UUID userId, UUID channelId, VkToolsDtos.DeleteRequest request) {
        requireManage(userId, channelId);
        return startJob(
                userId, channelId, "videos_delete", request, previewVideos(userId, channelId, request.filters()));
    }

    @Override
    public VkToolsDtos.PreviewResponse previewMembers(UUID userId, UUID channelId, VkToolsDtos.ScanFilters filters) {
        ChannelEntity channel = requireView(userId, channelId);
        requireGroup(channel);
        VkToolsLimits.validate("members_cleanup", filters);
        try {
            return previewItems(scanDeactivatedMembers(channel, tokens.requireChannelToken(channel), toMap(filters)));
        } catch (VkToolsVkException ex) {
            throw wrapVk(ex);
        }
    }

    @Override
    public VkToolsDtos.Job startMembersCleanup(UUID userId, UUID channelId, VkToolsDtos.DeleteRequest request) {
        requireManage(userId, channelId);
        return startJob(
                userId, channelId, "members_cleanup", request, previewMembers(userId, channelId, request.filters()));
    }

    @Override
    public VkToolsDtos.AuditResponse audit(UUID userId, UUID channelId) {
        ChannelEntity channel = requireView(userId, channelId);
        VkToolsTokenResolver.Token token = tokens.requireChannelToken(channel);
        try {
            String owner = ownerId(channel);
            Integer members = null;
            boolean verified = false;
            String description = null;
            String title = channel.getTitle();
            String screen = channel.getUsername();
            if ("group".equals(channel.getType()) || owner.startsWith("-")) {
                JsonNode group = firstItem(vk.call(
                        token.accessToken(),
                        token.rateKey(),
                        "groups.getById",
                        Map.of(
                                "group_id",
                                owner.replace("-", ""),
                                "fields",
                                "members_count,description,verified,screen_name,status")));
                if (group != null) {
                    title = textOr(group, "name", title);
                    screen = textOr(group, "screen_name", screen);
                    members = group.path("members_count").isNumber()
                            ? group.path("members_count").asInt()
                            : members;
                    verified = group.path("verified").asInt(0) == 1;
                    description = textOr(group, "description", null);
                }
            }
            Integer wallCount = countOf(
                    vk.call(token.accessToken(), token.rateKey(), "wall.get", Map.of("owner_id", owner, "count", "1")));
            Integer photoCount = countOf(vk.call(
                    token.accessToken(),
                    token.rateKey(),
                    "photos.get",
                    Map.of("owner_id", owner, "album_id", "wall", "count", "1")));
            Integer videoCount = countOf(vk.call(
                    token.accessToken(), token.rateKey(), "video.get", Map.of("owner_id", owner, "count", "1")));
            List<String> notes = new ArrayList<>();
            notes.add("Проверка выполнена токеном подключённого аккаунта VK.");
            if (wallCount != null && wallCount > VkToolsLimits.WALL_DELETE_MAX) {
                notes.add("На стене больше "
                        + VkToolsLimits.WALL_DELETE_MAX
                        + " записей: удаляйте частями, не больше "
                        + VkToolsLimits.WALL_DELETE_MAX
                        + " постов за один запуск.");
            }
            return new VkToolsDtos.AuditResponse(
                    channel.getId(),
                    title,
                    screen,
                    Long.parseLong(owner),
                    members,
                    wallCount,
                    photoCount,
                    videoCount,
                    verified,
                    description,
                    notes);
        } catch (VkToolsVkException ex) {
            throw wrapVk(ex);
        }
    }

    @Override
    public VkToolsDtos.GroupExport exportGroups(UUID userId, UUID workspaceId) {
        access.requirePermission(workspaceId, userId, "channels.view");
        List<VkToolsDtos.GroupExportItem> items = new ArrayList<>();
        for (ChannelEntity channel : channelRepository.findByWorkspaceIdAndDeletedAtIsNull(workspaceId)) {
            if (!"vk".equals(channel.getNetwork())) {
                continue;
            }
            String id = channel.getExternalId();
            String screen = channel.getUsername();
            String url = screen != null && !screen.isBlank()
                    ? "https://vk.com/" + screen.replace("@", "")
                    : "https://vk.com/" + (id.startsWith("-") ? "club" + id.substring(1) : "id" + id);
            items.add(new VkToolsDtos.GroupExportItem(id, channel.getTitle(), screen, url, "connected", null));
        }
        try {
            VkToolsTokenResolver.Token token = tokens.requireWorkspaceToken(workspaceId);
            int offset = 0;
            int totalCount = 0;
            int pageSize = VkToolsLimits.GROUPS_EXPORT_MAX;
            boolean lastPageFull = true;
            boolean firstPage = true;
            Map<String, Integer> indexById = new HashMap<>();
            for (int i = 0; i < items.size(); i++) {
                String normalized = normalizeGroupId(items.get(i).id());
                if (normalized != null) {
                    indexById.put(normalized, i);
                }
            }
            Set<String> seenVkIds = new HashSet<>();
            while (items.size() < GROUPS_EXPORT_FETCH_CAP && (totalCount == 0 || offset < totalCount || lastPageFull)) {
                if (!firstPage) {
                    sleeper.accept(GROUPS_EXPORT_PAGE_DELAY_MS);
                }
                firstPage = false;
                JsonNode response = callGroupsGet(token, pageSize, offset);
                Integer count = countOf(response);
                if (count != null && count > 0) {
                    totalCount = count;
                }
                JsonNode groups = itemsNode(response);
                int itemCount = groups.isArray() ? groups.size() : 0;
                int newUniqueCount = 0;
                if (groups.isArray()) {
                    for (JsonNode group : groups) {
                        if (items.size() >= GROUPS_EXPORT_FETCH_CAP) {
                            break;
                        }
                        String rawId = group.path("id").asText();
                        String id = "-" + rawId;
                        if (!seenVkIds.add(id)) {
                            continue;
                        }
                        newUniqueCount++;
                        String screen = textOr(group, "screen_name", null);
                        String url = groupUrl(rawId, screen);
                        Integer membersCount = membersCountOf(group);
                        Integer existingIndex = indexById.get(id);
                        if (existingIndex != null) {
                            VkToolsDtos.GroupExportItem existing = items.get(existingIndex);
                            items.set(
                                    existingIndex,
                                    new VkToolsDtos.GroupExportItem(
                                            existing.id(),
                                            firstNonBlank(group.path("name").asText(null), existing.name()),
                                            firstNonBlank(screen, existing.screenName()),
                                            firstNonBlank(url, existing.url()),
                                            existing.source(),
                                            membersCount != null ? membersCount : existing.membersCount()));
                            continue;
                        }
                        indexById.put(id, items.size());
                        items.add(new VkToolsDtos.GroupExportItem(
                                id, group.path("name").asText("Группа"), screen, url, "admin", membersCount));
                    }
                }
                log.info(
                        "VK groups.get export page offset={} totalCount={} itemsCount={} newUniqueCount={}",
                        offset,
                        totalCount,
                        itemCount,
                        newUniqueCount);
                lastPageFull = itemCount >= pageSize;
                if (itemCount == 0 || newUniqueCount == 0) {
                    break;
                }
                offset += pageSize;
                if (totalCount > 0 && offset >= totalCount && !lastPageFull) {
                    break;
                }
            }
            enrichMembersCount(token, items);
        } catch (ApiException ex) {
            if (!ProblemCodes.CHANNEL_REAUTH_REQUIRED.equals(ex.getCode())) {
                throw ex;
            }
        } catch (VkToolsVkException ex) {
            throw wrapVk(ex);
        }
        return new VkToolsDtos.GroupExport(items);
    }

    @Override
    public VkToolsDtos.GroupExportFile exportGroupsFile(UUID userId, UUID workspaceId, String format) {
        VkToolsDtos.GroupExport export = exportGroups(userId, workspaceId);
        boolean xlsx = format != null && "xlsx".equalsIgnoreCase(format.trim());
        if (xlsx) {
            return new VkToolsDtos.GroupExportFile(
                    "vk-groups.xlsx",
                    VkToolsGroupsExporter.XLSX_CONTENT_TYPE,
                    VkToolsGroupsExporter.toXlsx(export.items()));
        }
        return new VkToolsDtos.GroupExportFile(
                "vk-groups.csv", VkToolsGroupsExporter.CSV_CONTENT_TYPE, VkToolsGroupsExporter.toCsv(export.items()));
    }

    @Override
    public VkToolsDtos.JobList listJobs(UUID userId, UUID workspaceId) {
        access.requirePermission(workspaceId, userId, "channels.view");
        return new VkToolsDtos.JobList(jobRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId).stream()
                .map(this::toDto)
                .toList());
    }

    @Override
    public VkToolsDtos.Job getJob(UUID userId, UUID workspaceId, UUID jobId) {
        access.requirePermission(workspaceId, userId, "channels.view");
        return toDto(requireJob(workspaceId, jobId));
    }

    @Override
    @Transactional
    public VkToolsDtos.Job cancelJob(UUID userId, UUID workspaceId, UUID jobId) {
        access.requirePermission(workspaceId, userId, "channels.manage");
        VkToolJobEntity job = requireJob(workspaceId, jobId);
        if (List.of("succeeded", "failed", "cancelled").contains(job.getStatus())) {
            return toDto(job);
        }
        job.setCancelRequested(true);
        if ("queued".equals(job.getStatus()) || job.getStatus().startsWith("paused_")) {
            job.setStatus("cancelled");
            job.setFinishedAt(Instant.now());
        }
        job.setUpdatedAt(Instant.now());
        return toDto(jobRepository.save(job));
    }

    @Override
    @Transactional
    public VkToolsDtos.Job resumeJob(UUID userId, UUID workspaceId, UUID jobId) {
        access.requirePermission(workspaceId, userId, "channels.manage");
        VkToolJobEntity job = requireJob(workspaceId, jobId);
        if (!job.getStatus().startsWith("paused_")) {
            throw new ApiException(
                    HttpStatus.CONFLICT, ProblemCodes.CONFLICT, "Возобновить можно только приостановленную задачу");
        }
        job.setStatus("queued");
        job.setErrorCode(null);
        job.setErrorMessage(null);
        job.setUpdatedAt(Instant.now());
        return toDto(jobRepository.save(job));
    }

    List<ScanItem> scanWall(ChannelEntity channel, VkToolsTokenResolver.Token token, Map<String, Object> filters) {
        VkToolsLimits.validate("wall_delete", filters);
        String source = VkToolsFilters.text(filters, "source");
        if ("links".equals(source)) {
            return scanWallLinks(channel, token, filters);
        }
        return scanWallWindow(channel, token, filters);
    }

    private List<ScanItem> scanWallWindow(
            ChannelEntity channel, VkToolsTokenResolver.Token token, Map<String, Object> filters) {
        List<ScanItem> matched = new ArrayList<>();
        int offset = Math.max(
                0, VkToolsFilters.integer(filters, "offset") == null ? 0 : VkToolsFilters.integer(filters, "offset"));
        Integer requested = VkToolsFilters.integer(filters, "limit");
        int window = VkToolsLimits.resolveCap("wall_delete", requested, 100);
        window = Math.min(window, properties.getMaxScanItems());
        int remaining = window;
        int pageSize = Math.min(Math.max(1, properties.getPageSize()), VkToolsLimits.WALL_GET_PAGE_MAX);
        String owner = ownerId(channel);
        String wallFilter = VkToolsFilters.wallApiFilter(VkToolsFilters.text(filters, "authorFilter"));
        while (remaining > 0) {
            int count = Math.min(pageSize, remaining);
            JsonNode response = vk.call(
                    token.accessToken(),
                    token.rateKey(),
                    "wall.get",
                    Map.of(
                            "owner_id",
                            owner,
                            "filter",
                            wallFilter,
                            "offset",
                            Integer.toString(offset),
                            "count",
                            Integer.toString(count)));
            JsonNode items = itemsNode(response);
            if (!items.isArray() || items.isEmpty()) {
                break;
            }
            for (JsonNode item : items) {
                remaining--;
                offset++;
                if (VkToolsFilters.matchesWall(item, filters)) {
                    matched.add(wallScanItem(item, owner, false));
                }
                if (remaining <= 0) {
                    break;
                }
            }
            if (items.size() < count) {
                break;
            }
        }
        return matched;
    }

    private List<ScanItem> scanWallLinks(
            ChannelEntity channel, VkToolsTokenResolver.Token token, Map<String, Object> filters) {
        List<VkWallLinkParser.WallPostRef> refs = VkWallLinkParser.parseAll(VkToolsFilters.strings(filters, "links"));
        if (refs.isEmpty()) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    ProblemCodes.VALIDATION_FAILED,
                    "Укажите ссылки на посты вида vk.com/wall...");
        }
        if (refs.size() > VkToolsLimits.WALL_LINKS_MAX) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    ProblemCodes.VALIDATION_FAILED,
                    "Максимум "
                            + VkToolsLimits.WALL_LINKS_MAX
                            + " ссылок на посты за один запуск. Защита от капчи и лимитов VK.");
        }
        List<ScanItem> matched = new ArrayList<>();
        int batchSize = VkToolsLimits.WALL_GET_BY_ID_BATCH_MAX;
        for (int i = 0; i < refs.size(); i += batchSize) {
            List<VkWallLinkParser.WallPostRef> batch = refs.subList(i, Math.min(refs.size(), i + batchSize));
            String posts = batch.stream()
                    .map(VkWallLinkParser.WallPostRef::key)
                    .reduce((a, b) -> a + "," + b)
                    .orElse("");
            JsonNode response = vk.call(token.accessToken(), token.rateKey(), "wall.getById", Map.of("posts", posts));
            JsonNode items = itemsNode(response);
            if (!items.isArray()) {
                continue;
            }
            for (JsonNode item : items) {
                if (VkToolsFilters.matchesWall(item, filters)) {
                    String owner = item.path("owner_id").asText(ownerId(channel));
                    matched.add(wallScanItem(item, owner, true));
                }
            }
        }
        return matched;
    }

    private static ScanItem wallScanItem(JsonNode item, String owner, boolean uniqueByOwner) {
        String postId = item.path("id").asText();
        String id = uniqueByOwner ? owner + "_" + postId : postId;
        return new ScanItem(
                id,
                trimTitle(item.path("text").asText("Пост " + postId)),
                Instant.ofEpochSecond(item.path("date").asLong(0)),
                Map.of("post_id", postId, "owner_id", owner));
    }

    List<ScanItem> scanPhotos(ChannelEntity channel, VkToolsTokenResolver.Token token, Map<String, Object> filters) {
        VkToolsLimits.validate("photos_delete", filters);
        String album = VkToolsFilters.text(filters, "albumId");
        if (album == null) {
            album = "wall";
        }
        return scanPages(
                channel,
                token,
                filters,
                "photos_delete",
                "photos.get",
                Map.of("owner_id", ownerId(channel), "album_id", album),
                VkToolsLimits.PHOTOS_GET_PAGE_MAX,
                VkToolsFilters::matchesDated,
                item -> new ScanItem(
                        item.path("id").asText(),
                        "Фото " + item.path("id").asText(),
                        Instant.ofEpochSecond(item.path("date").asLong(0)),
                        Map.of("photo_id", item.path("id").asText(), "owner_id", ownerId(channel))));
    }

    List<ScanItem> scanVideos(ChannelEntity channel, VkToolsTokenResolver.Token token, Map<String, Object> filters) {
        VkToolsLimits.validate("videos_delete", filters);
        return scanPages(
                channel,
                token,
                filters,
                "videos_delete",
                "video.get",
                Map.of("owner_id", ownerId(channel)),
                VkToolsLimits.VIDEO_GET_PAGE_MAX,
                VkToolsFilters::matchesDated,
                item -> new ScanItem(
                        item.path("id").asText(),
                        trimTitle(item.path("title")
                                .asText("Видео " + item.path("id").asText())),
                        Instant.ofEpochSecond(item.path("date")
                                .asLong(item.path("adding_date").asLong(0))),
                        Map.of(
                                "video_id",
                                item.path("id").asText(),
                                "owner_id",
                                item.path("owner_id").asText(ownerId(channel)))));
    }

    List<ScanItem> scanDeactivatedMembers(
            ChannelEntity channel, VkToolsTokenResolver.Token token, Map<String, Object> filters) {
        VkToolsLimits.validate("members_cleanup", filters);
        List<ScanItem> matched = new ArrayList<>();
        int offset = 0;
        int scanned = 0;
        Integer limit = VkToolsFilters.integer(filters, "limit");
        int cap = VkToolsLimits.resolveCap("members_cleanup", limit, VkToolsLimits.MEMBERS_CLEANUP_MAX);
        String groupId = ownerId(channel).replace("-", "");
        int pageSize = VkToolsLimits.GROUPS_GET_MEMBERS_PAGE_MAX;
        while (scanned < properties.getMaxScanItems() && matched.size() < cap) {
            JsonNode response = vk.call(
                    token.accessToken(),
                    token.rateKey(),
                    "groups.getMembers",
                    Map.of(
                            "group_id",
                            groupId,
                            "offset",
                            Integer.toString(offset),
                            "count",
                            Integer.toString(pageSize)));
            JsonNode ids = itemsNode(response);
            if (!ids.isArray() || ids.isEmpty()) {
                break;
            }
            List<String> batch = new ArrayList<>();
            for (JsonNode idNode : ids) {
                batch.add(idNode.asText());
                if (batch.size() == 100) {
                    collectDeactivated(token, batch, matched, cap);
                    batch.clear();
                }
            }
            if (!batch.isEmpty()) {
                collectDeactivated(token, batch, matched, cap);
            }
            scanned += ids.size();
            offset += ids.size();
            if (ids.size() < pageSize) {
                break;
            }
        }
        String gid = ownerId(channel).replace("-", "");
        return matched.stream()
                .map(item -> new ScanItem(
                        item.id(),
                        item.title(),
                        item.date(),
                        Map.of("user_id", item.vkParams().get("user_id"), "group_id", gid)))
                .toList();
    }

    void deleteItem(String tool, VkToolsTokenResolver.Token token, ScanItem item) {
        switch (tool) {
            case "wall_delete" -> vk.call(token.accessToken(), token.rateKey(), "wall.delete", item.vkParams());
            case "photos_delete" -> vk.call(
                    token.accessToken(),
                    token.rateKey(),
                    "photos.delete",
                    Map.of(
                            "owner_id",
                            item.vkParams().get("owner_id"),
                            "photo_id",
                            item.vkParams().get("photo_id")));
            case "videos_delete" -> vk.call(
                    token.accessToken(),
                    token.rateKey(),
                    "video.delete",
                    Map.of(
                            "owner_id",
                            item.vkParams().get("owner_id"),
                            "video_id",
                            item.vkParams().get("video_id"),
                            "target_id",
                            item.vkParams().get("owner_id")));
            case "members_cleanup" -> vk.call(
                    token.accessToken(),
                    token.rateKey(),
                    "groups.removeUser",
                    Map.of(
                            "group_id",
                            item.vkParams().get("group_id"),
                            "user_id",
                            item.vkParams().get("user_id")));
            default -> throw new IllegalStateException("Unknown tool " + tool);
        }
    }

    List<ScanItem> scanForJob(VkToolJobEntity job, ChannelEntity channel, VkToolsTokenResolver.Token token) {
        Map<String, Object> filters = job.getFilters();
        VkToolsLimits.validate(job.getTool(), filters);
        return switch (job.getTool()) {
            case "wall_delete" -> scanWall(channel, token, filters);
            case "photos_delete" -> scanPhotos(channel, token, filters);
            case "videos_delete" -> scanVideos(channel, token, filters);
            case "members_cleanup" -> scanDeactivatedMembers(channel, token, filters);
            default -> List.of();
        };
    }

    private void collectDeactivated(
            VkToolsTokenResolver.Token token, List<String> batch, List<ScanItem> matched, int cap) {
        JsonNode users = vk.call(
                token.accessToken(),
                token.rateKey(),
                "users.get",
                Map.of("user_ids", String.join(",", batch), "fields", "deactivated"));
        if (!users.isArray()) {
            return;
        }
        for (JsonNode user : users) {
            if (matched.size() >= cap) {
                return;
            }
            String deactivated = user.path("deactivated").asText("");
            if ("deleted".equals(deactivated) || "banned".equals(deactivated)) {
                String id = user.path("id").asText();
                matched.add(new ScanItem(
                        id,
                        (user.path("first_name").asText("") + " "
                                        + user.path("last_name").asText(""))
                                .trim(),
                        Instant.now(),
                        Map.of("user_id", id, "group_id", "")));
            }
        }
    }

    private List<ScanItem> scanPages(
            ChannelEntity channel,
            VkToolsTokenResolver.Token token,
            Map<String, Object> filters,
            String tool,
            String method,
            Map<String, String> baseParams,
            int methodPageMax,
            MatchFn matcher,
            ItemMapper mapper) {
        List<ScanItem> matched = new ArrayList<>();
        int offset = 0;
        int scanned = 0;
        Integer limit = VkToolsFilters.integer(filters, "limit");
        int cap = VkToolsLimits.resolveCap(tool, limit, VkToolsLimits.maxItems(tool));
        cap = Math.min(cap, properties.getMaxScanItems());
        int pageSize = Math.min(Math.max(1, properties.getPageSize()), methodPageMax);
        while (scanned < properties.getMaxScanItems() && matched.size() < cap) {
            Map<String, String> params = new LinkedHashMap<>(baseParams);
            params.put("count", Integer.toString(pageSize));
            params.put("offset", Integer.toString(offset));
            JsonNode response = vk.call(token.accessToken(), token.rateKey(), method, params);
            JsonNode items = itemsNode(response);
            if (!items.isArray() || items.isEmpty()) {
                break;
            }
            for (JsonNode item : items) {
                scanned++;
                if (matcher.matches(item, filters)) {
                    matched.add(mapper.map(item));
                    if (matched.size() >= cap) {
                        break;
                    }
                }
                if (scanned >= properties.getMaxScanItems()) {
                    break;
                }
            }
            offset += items.size();
            if (items.size() < pageSize) {
                break;
            }
        }
        return matched.stream().map(item -> withGroup(channel, item)).toList();
    }

    private ScanItem withGroup(ChannelEntity channel, ScanItem item) {
        if (!item.vkParams().containsKey("group_id")
                || !item.vkParams().get("group_id").isBlank()) {
            return item;
        }
        Map<String, String> params = new LinkedHashMap<>(item.vkParams());
        params.put("group_id", ownerId(channel).replace("-", ""));
        return new ScanItem(item.id(), item.title(), item.date(), params);
    }

    private VkToolsDtos.Job startJob(
            UUID userId,
            UUID channelId,
            String tool,
            VkToolsDtos.DeleteRequest request,
            VkToolsDtos.PreviewResponse preview) {
        ChannelEntity channel = requireManage(userId, channelId);
        if (request == null || !Boolean.TRUE.equals(request.confirm())) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "Подтвердите удаление перед запуском");
        }
        if (request.confirmCount() == null || request.confirmCount() != preview.matchedCount()) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    ProblemCodes.CONFLICT,
                    "Число совпадений изменилось. Обновите предпросмотр и подтвердите снова.");
        }
        if (preview.matchedCount() <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ProblemCodes.VALIDATION_FAILED, "Нет объектов для удаления");
        }
        VkToolsLimits.validate(tool, request.filters());
        if (preview.matchedCount() > VkToolsLimits.maxItems(tool)) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    ProblemCodes.VALIDATION_FAILED,
                    "Максимум "
                            + VkToolsLimits.maxItems(tool)
                            + " "
                            + VkToolsLimits.itemNoun(tool)
                            + " за один запуск. Защита от капчи и лимитов VK.");
        }
        jobRepository
                .findFirstByChannelIdAndToolAndStatusIn(channel.getId(), tool, OPEN_STATUSES)
                .ifPresent(existing -> {
                    throw new ApiException(
                            HttpStatus.CONFLICT, ProblemCodes.CONFLICT, "Для этого канала уже запущена такая задача");
                });
        VkToolJobEntity job = new VkToolJobEntity();
        job.setId(UuidV7.generate());
        job.setWorkspaceId(channel.getWorkspaceId());
        job.setChannelId(channel.getId());
        job.setCreatedBy(userId);
        job.setTool(tool);
        job.setStatus("queued");
        job.setFilters(toMap(request.filters()));
        job.setMatchedCount(preview.matchedCount());
        job.setCreatedAt(Instant.now());
        job.setUpdatedAt(Instant.now());
        return toDto(jobRepository.save(job));
    }

    private ChannelEntity requireView(UUID userId, UUID channelId) {
        ChannelEntity channel = tokens.requireVkChannel(channelId);
        access.requirePermission(channel.getWorkspaceId(), userId, "channels.view");
        return channel;
    }

    private ChannelEntity requireManage(UUID userId, UUID channelId) {
        ChannelEntity channel = tokens.requireVkChannel(channelId);
        access.requirePermission(channel.getWorkspaceId(), userId, "channels.manage");
        return channel;
    }

    private void requireGroup(ChannelEntity channel) {
        if (!"group".equals(channel.getType()) && !ownerId(channel).startsWith("-")) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    ProblemCodes.VALIDATION_FAILED,
                    "Очистка участников доступна только для групп");
        }
    }

    private VkToolJobEntity requireJob(UUID workspaceId, UUID jobId) {
        return jobRepository
                .findByIdAndWorkspaceId(jobId, workspaceId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "Job not found"));
    }

    private VkToolsDtos.ResolveResponse describeId(VkToolsTokenResolver.Token token, String query, long signedId) {
        if (signedId < 0) {
            JsonNode group = firstItem(vk.call(
                    token.accessToken(),
                    token.rateKey(),
                    "groups.getById",
                    Map.of(
                            "group_id",
                            Long.toString(Math.abs(signedId)),
                            "fields",
                            "photo_100,photo_200,screen_name,type")));
            if (group == null) {
                throw new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "Группа не найдена");
            }
            String type = normalizeGroupType(textOr(group, "type", "group"));
            long id = Math.abs(signedId);
            String screen = textOr(group, "screen_name", originalScreenName(type, id));
            return new VkToolsDtos.ResolveResponse(
                    query,
                    type,
                    id,
                    signedId,
                    textOr(group, "name", "Группа"),
                    screen,
                    firstNonBlank(textOr(group, "photo_200", null), textOr(group, "photo_100", null)),
                    "https://vk.ru/" + screen,
                    "https://vk.ru/" + originalScreenName(type, id));
        }
        JsonNode users = vk.call(
                token.accessToken(),
                token.rateKey(),
                "users.get",
                Map.of("user_ids", Long.toString(signedId), "fields", "photo_100,photo_200,screen_name"));
        JsonNode user = users.isArray() && !users.isEmpty() ? users.get(0) : users;
        if (user == null || user.isMissingNode() || !user.has("id")) {
            throw new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, "Пользователь не найден");
        }
        String screen = textOr(user, "screen_name", "id" + signedId);
        String name = (user.path("first_name").asText("") + " "
                        + user.path("last_name").asText(""))
                .trim();
        return new VkToolsDtos.ResolveResponse(
                query,
                "user",
                signedId,
                signedId,
                name.isBlank() ? "Пользователь" : name,
                screen,
                firstNonBlank(textOr(user, "photo_200", null), textOr(user, "photo_100", null)),
                "https://vk.ru/" + screen,
                "https://vk.ru/id" + signedId);
    }

    private VkToolsDtos.PreviewResponse previewItems(List<ScanItem> items) {
        List<VkToolsDtos.PreviewItem> sample = items.stream()
                .limit(20)
                .map(item -> new VkToolsDtos.PreviewItem(item.id(), item.title(), item.date()))
                .toList();
        return new VkToolsDtos.PreviewResponse(items.size(), items.size(), sample);
    }

    static Map<String, Object> toMap(VkToolsDtos.ScanFilters filters) {
        Map<String, Object> map = new LinkedHashMap<>();
        if (filters == null) {
            return map;
        }
        if (filters.from() != null) {
            map.put("from", filters.from().toString());
        }
        if (filters.to() != null) {
            map.put("to", filters.to().toString());
        }
        if (filters.onlyReposts() != null) {
            map.put("onlyReposts", filters.onlyReposts());
        }
        if (filters.onlyWithLinks() != null) {
            map.put("onlyWithLinks", filters.onlyWithLinks());
        }
        if (filters.keyword() != null) {
            map.put("keyword", filters.keyword());
        }
        if (filters.limit() != null) {
            map.put("limit", filters.limit());
        }
        if (filters.albumId() != null) {
            map.put("albumId", filters.albumId());
        }
        if (filters.source() != null) {
            map.put("source", filters.source());
        }
        if (filters.links() != null && !filters.links().isEmpty()) {
            map.put("links", filters.links());
        }
        if (filters.offset() != null) {
            map.put("offset", filters.offset());
        }
        if (filters.authorFilter() != null) {
            map.put("authorFilter", filters.authorFilter());
        }
        if (filters.attachmentTypes() != null && !filters.attachmentTypes().isEmpty()) {
            map.put("attachmentTypes", filters.attachmentTypes());
        }
        putIfPresent(map, "likesFrom", filters.likesFrom());
        putIfPresent(map, "likesTo", filters.likesTo());
        putIfPresent(map, "commentsFrom", filters.commentsFrom());
        putIfPresent(map, "commentsTo", filters.commentsTo());
        putIfPresent(map, "viewsFrom", filters.viewsFrom());
        putIfPresent(map, "viewsTo", filters.viewsTo());
        putIfPresent(map, "repostsFrom", filters.repostsFrom());
        putIfPresent(map, "repostsTo", filters.repostsTo());
        putIfPresent(map, "likesViewsFrom", filters.likesViewsFrom());
        putIfPresent(map, "likesViewsTo", filters.likesViewsTo());
        putIfPresent(map, "commentsViewsFrom", filters.commentsViewsFrom());
        putIfPresent(map, "commentsViewsTo", filters.commentsViewsTo());
        putIfPresent(map, "repostsViewsFrom", filters.repostsViewsFrom());
        putIfPresent(map, "repostsViewsTo", filters.repostsViewsTo());
        if (filters.allowWords() != null && !filters.allowWords().isEmpty()) {
            map.put("allowWords", filters.allowWords());
        }
        if (filters.denyWords() != null && !filters.denyWords().isEmpty()) {
            map.put("denyWords", filters.denyWords());
        }
        if (filters.checkRepostText() != null) {
            map.put("checkRepostText", filters.checkRepostText());
        }
        return map;
    }

    private static void putIfPresent(Map<String, Object> map, String key, Object value) {
        if (value != null) {
            map.put(key, value);
        }
    }

    VkToolsDtos.Job toDto(VkToolJobEntity job) {
        return new VkToolsDtos.Job(
                job.getId(),
                job.getWorkspaceId(),
                job.getChannelId(),
                job.getTool(),
                job.getStatus(),
                job.getFilters(),
                job.getMatchedCount(),
                job.getProcessedCount(),
                job.getDeletedCount(),
                job.getFailedCount(),
                job.isCancelRequested(),
                job.getErrorCode(),
                job.getErrorMessage(),
                job.getCreatedAt(),
                job.getStartedAt(),
                job.getFinishedAt());
    }

    static String ownerId(ChannelEntity channel) {
        String external = channel.getExternalId() == null ? "" : channel.getExternalId();
        if ("profile".equals(channel.getType())) {
            return external.replace("-", "");
        }
        if (external.startsWith("-")) {
            return external;
        }
        if ("group".equals(channel.getType())
                || "page".equals(channel.getType())
                || "event".equals(channel.getType())) {
            return "-" + external;
        }
        return external;
    }

    private static JsonNode itemsNode(JsonNode response) {
        if (response == null) {
            return com.fasterxml.jackson.databind.node.MissingNode.getInstance();
        }
        if (response.isArray()) {
            return response;
        }
        if (response.path("items").isArray()) {
            return response.path("items");
        }
        if (response.path("groups").isArray()) {
            return response.path("groups");
        }
        return response.path("items");
    }

    private static JsonNode firstItem(JsonNode response) {
        if (response == null) {
            return null;
        }
        if (response.isArray() && !response.isEmpty()) {
            return response.get(0);
        }
        JsonNode items = response.path("items");
        if (items.isArray() && !items.isEmpty()) {
            return items.get(0);
        }
        JsonNode groups = response.path("groups");
        if (groups.isArray() && !groups.isEmpty()) {
            return groups.get(0);
        }
        return response.has("id") ? response : null;
    }

    private static Integer countOf(JsonNode response) {
        if (response == null) {
            return null;
        }
        if (response.path("count").isNumber()) {
            return response.path("count").asInt();
        }
        return null;
    }

    private static String textOr(JsonNode node, String field, String fallback) {
        String value = node.path(field).asText(null);
        return value == null || value.isBlank() ? fallback : value;
    }

    private static String trimTitle(String text) {
        if (text == null || text.isBlank()) {
            return "Без текста";
        }
        String compact = text.replace('\n', ' ').trim();
        return compact.length() > 80 ? compact.substring(0, 80) : compact;
    }

    private static boolean isGroupType(String type) {
        String value = type == null ? "" : type.toLowerCase(Locale.ROOT);
        return value.equals("group") || value.equals("page") || value.equals("event");
    }

    private static String normalizeGroupType(String type) {
        String value = type == null ? "group" : type.toLowerCase(Locale.ROOT);
        if ("page".equals(value) || "event".equals(value) || "group".equals(value)) {
            return value;
        }
        return "group";
    }

    private static String originalScreenName(String type, long id) {
        return switch (type) {
            case "page" -> "public" + id;
            case "event" -> "event" + id;
            default -> "club" + id;
        };
    }

    private static String firstNonBlank(String first, String second) {
        if (first != null && !first.isBlank()) {
            return first;
        }
        return second;
    }

    private void enrichMembersCount(VkToolsTokenResolver.Token token, List<VkToolsDtos.GroupExportItem> items) {
        List<Integer> missing = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).membersCount() == null && vkGroupId(items.get(i).id()) != null) {
                missing.add(i);
            }
        }
        for (int start = 0; start < missing.size(); start += GROUPS_GET_BY_ID_BATCH) {
            if (start > 0) {
                sleeper.accept(GROUPS_EXPORT_PAGE_DELAY_MS);
            }
            int end = Math.min(missing.size(), start + GROUPS_GET_BY_ID_BATCH);
            List<String> ids = new ArrayList<>();
            for (int i = start; i < end; i++) {
                ids.add(vkGroupId(items.get(missing.get(i)).id()));
            }
            JsonNode response = callGroupsGetById(token, String.join(",", ids));
            JsonNode groups = itemsNode(response);
            if (!groups.isArray()) {
                continue;
            }
            Map<String, JsonNode> byId = new HashMap<>();
            for (JsonNode group : groups) {
                byId.put("-" + group.path("id").asText(), group);
            }
            for (int i = start; i < end; i++) {
                int itemIndex = missing.get(i);
                VkToolsDtos.GroupExportItem existing = items.get(itemIndex);
                JsonNode group = byId.get(normalizeGroupId(existing.id()));
                if (group == null) {
                    continue;
                }
                String rawId = group.path("id").asText();
                String screen = firstNonBlank(textOr(group, "screen_name", null), existing.screenName());
                items.set(
                        itemIndex,
                        new VkToolsDtos.GroupExportItem(
                                existing.id(),
                                firstNonBlank(group.path("name").asText(null), existing.name()),
                                screen,
                                firstNonBlank(groupUrl(rawId, screen), existing.url()),
                                existing.source(),
                                membersCountOf(group)));
            }
        }
    }

    private JsonNode callGroupsGetById(VkToolsTokenResolver.Token token, String groupIds) {
        return callVkWithRetry(token, "groups.getById", Map.of("group_ids", groupIds, "fields", GROUPS_EXPORT_FIELDS));
    }

    private JsonNode callGroupsGet(VkToolsTokenResolver.Token token, int pageSize, int offset) {
        return callVkWithRetry(
                token,
                "groups.get",
                Map.of(
                        "extended",
                        "1",
                        "fields",
                        GROUPS_EXPORT_FIELDS,
                        "filter",
                        "admin",
                        "count",
                        Integer.toString(pageSize),
                        "offset",
                        Integer.toString(offset)));
    }

    private JsonNode callVkWithRetry(VkToolsTokenResolver.Token token, String method, Map<String, String> params) {
        VkToolsVkException lastRateLimit = null;
        for (int attempt = 1; attempt <= GROUPS_EXPORT_MAX_ATTEMPTS; attempt++) {
            try {
                return vk.call(token.accessToken(), token.rateKey(), method, params);
            } catch (VkToolsVkException ex) {
                Integer code = ex.getErrorCode();
                if (code != null
                        && (code == VkToolsVkException.TOO_MANY_REQUESTS
                                || code == VkToolsVkException.FLOOD_CONTROL
                                || code == VkToolsVkException.RATE_LIMIT_REACHED)
                        && attempt < GROUPS_EXPORT_MAX_ATTEMPTS) {
                    log.warn("VK {} export rate limit code={} attempt={}, retrying", method, code, attempt);
                    sleeper.accept(GROUPS_EXPORT_PAGE_DELAY_MS * attempt);
                    lastRateLimit = ex;
                    continue;
                }
                throw ex;
            }
        }
        throw lastRateLimit == null
                ? new VkToolsVkException(VkToolsVkException.TOO_MANY_REQUESTS, method, "VK ограничил частоту запросов")
                : lastRateLimit;
    }

    private static Integer membersCountOf(JsonNode group) {
        if (group == null || !group.path("members_count").isNumber()) {
            return null;
        }
        return group.path("members_count").asInt();
    }

    private static String normalizeGroupId(String id) {
        if (id == null || id.isBlank()) {
            return null;
        }
        String trimmed = id.trim();
        if (trimmed.startsWith("-")) {
            return trimmed;
        }
        if (trimmed.chars().allMatch(Character::isDigit)) {
            return "-" + trimmed;
        }
        return trimmed;
    }

    private static String vkGroupId(String id) {
        String normalized = normalizeGroupId(id);
        if (normalized == null || !normalized.startsWith("-")) {
            return null;
        }
        String numeric = normalized.substring(1);
        return numeric.chars().allMatch(Character::isDigit) ? numeric : null;
    }

    private static String groupUrl(String rawId, String screen) {
        if (screen != null && !screen.isBlank()) {
            return "https://vk.com/" + screen.replace("@", "");
        }
        if (rawId == null || rawId.isBlank()) {
            return null;
        }
        String numeric = rawId.startsWith("-") ? rawId.substring(1) : rawId;
        return "https://vk.com/club" + numeric;
    }

    private static void sleepQuietly(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    static ApiException wrapVk(VkToolsVkException ex) {
        if (ex.captchaNeeded()) {
            return new ApiException(
                    HttpStatus.CONFLICT,
                    "vk_captcha_needed",
                    "VK запросил капчу. Подождите и повторите позже, не обновляйте страницу слишком часто.");
        }
        if (ex.tooManyRequests()) {
            return new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    ProblemCodes.RATE_LIMITED,
                    "VK ограничил частоту запросов. Подождите и повторите.");
        }
        if (ex.floodControl()) {
            return new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "vk_flood_control",
                    "Сработал flood-лимит VK. Сделайте паузу и продолжите позже.");
        }
        if (ex.rateLimitReached()) {
            return new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "vk_rate_limit_reached",
                    "Достигнут количественный лимит метода VK. Сделайте паузу и продолжите позже.");
        }
        return new ApiException(
                HttpStatus.BAD_GATEWAY, ProblemCodes.INGEST_SOURCE_UNREACHABLE, "VK API: " + ex.getMessage());
    }

    record ScanItem(String id, String title, Instant date, Map<String, String> vkParams) {}

    @FunctionalInterface
    private interface MatchFn {
        boolean matches(JsonNode item, Map<String, Object> filters);
    }

    @FunctionalInterface
    private interface ItemMapper {
        ScanItem map(JsonNode item);
    }
}
