package ru.posts.api.post;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import ru.posts.api.auth.mail.LoggingAuthMailSender;
import ru.posts.common.uuid.UuidV7;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.PostEntity;
import ru.posts.persistence.entity.PostVariantEntity;
import ru.posts.persistence.entity.PublicationEntity;
import ru.posts.persistence.jdbc.PublicationDispatchRow;
import ru.posts.persistence.jdbc.PublicationDispatcherJdbc;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.PostRepository;
import ru.posts.persistence.repository.PostVariantRepository;
import ru.posts.persistence.repository.PublicationRepository;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@ActiveProfiles("test")
class PostsApiIntegrationTest {

    private static final Pattern TOKEN_IN_BODY = Pattern.compile("token=([A-Za-z0-9_-]+)");

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("posts")
            .withUsername("posts")
            .withPassword("posts");

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    LoggingAuthMailSender mailSender;

    @Autowired
    ChannelRepository channelRepository;

    @Autowired
    PublicationRepository publicationRepository;

    @Autowired
    PostRepository postRepository;

    @Autowired
    PostVariantRepository postVariantRepository;

    @Autowired
    PublicationDispatcherJdbc publicationDispatcherJdbc;

    @BeforeEach
    void setUp() {
        mailSender.clear();
    }

    @Test
    @DisplayName("create draft + schedule materializes publications; calendar filters")
    void createScheduleAndCalendar() throws Exception {
        String token = registerVerifyLogin("posts-a-" + UUID.randomUUID() + "@example.com", "Owner A");
        UUID workspaceId = firstWorkspaceId(token);
        ChannelEntity channel = seedChannel(workspaceId, "vk");

        Instant scheduledAt = Instant.parse("2026-11-25T12:00:00Z");
        JsonNode created = readJson(mockMvc.perform(post("/api/v1/posts")
                        .with(csrf())
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "workspaceId", workspaceId.toString(),
                                "title", "Hello calendar",
                                "baseContent", Map.of("text", "Привет Posts", "mediaIds", List.of()),
                                "scheduledAt", scheduledAt.toString(),
                                "timezone", "Europe/Moscow",
                                "ad", false,
                                "variants",
                                        List.of(Map.of(
                                                "channelId",
                                                channel.getId().toString(),
                                                "network",
                                                "vk",
                                                "content",
                                                Map.of("text", "Привет VK")))))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("scheduled"))
                .andExpect(jsonPath("$.contentKind").value("post"))
                .andExpect(jsonPath("$.sourceType").value("manual"))
                .andExpect(jsonPath("$.variants[0].channelId")
                        .value(channel.getId().toString()))
                .andReturn());

        UUID postId = UUID.fromString(created.get("id").asText());
        List<PublicationEntity> pubs = publicationRepository.findByPostId(postId);
        assertThat(pubs).isNotEmpty();
        assertThat(pubs.getFirst().getState()).isEqualTo("pending");
        assertThat(pubs.getFirst().getIdempotencyKey()).isNotBlank();

        mockMvc.perform(get("/api/v1/calendar")
                        .header("Authorization", bearer(token))
                        .param("workspaceId", workspaceId.toString())
                        .param("from", scheduledAt.minus(1, ChronoUnit.HOURS).toString())
                        .param("to", scheduledAt.plus(1, ChronoUnit.DAYS).toString())
                        .param("timezone", "Europe/Moscow")
                        .param("channelId", channel.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(postId.toString()))
                .andExpect(jsonPath("$[0].contentKind").value("post"));

        mockMvc.perform(get("/api/v1/calendar")
                        .header("Authorization", bearer(token))
                        .param("workspaceId", workspaceId.toString())
                        .param("from", scheduledAt.minus(1, ChronoUnit.HOURS).toString())
                        .param("to", scheduledAt.plus(1, ChronoUnit.DAYS).toString())
                        .param("ad", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(postId.toString()))
                .andExpect(jsonPath("$[0].channelTitles[0]").value("Test vk"));

        mockMvc.perform(get("/api/v1/posts")
                        .header("Authorization", bearer(token))
                        .param("workspaceId", workspaceId.toString())
                        .param("authorId", created.get("authorId").asText())
                        .param("sort", "scheduledAt_asc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(postId.toString()));

        mockMvc.perform(post("/api/v1/posts/preview")
                        .with(csrf())
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("network", "tg", "content", Map.of("text", "<b>bold</b>")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.html").value("<b>bold</b>"));
    }

    @Test
    @DisplayName("calendar includes published posts without scheduledAt and returns group titles")
    void calendarShowsPublishedPostsAndGroups() throws Exception {
        String token = registerVerifyLogin("posts-cal-pub-" + UUID.randomUUID() + "@example.com", "Owner Cal");
        UUID workspaceId = firstWorkspaceId(token);
        ChannelEntity channel = seedChannel(workspaceId, "ok");
        Instant publishedAt = Instant.parse("2026-12-10T09:30:00Z");

        PostEntity published = new PostEntity();
        published.setId(UuidV7.generate());
        published.setWorkspaceId(workspaceId);
        published.setTitle("Already published");
        published.setBaseContent(Map.of("text", "done"));
        published.setStatus("published");
        published.setAd(true);
        published.setTimezone("Europe/Moscow");
        published.setCreatedAt(Instant.now());
        published.setUpdatedAt(Instant.now());
        postRepository.save(published);

        PostVariantEntity variant = new PostVariantEntity();
        variant.setId(UuidV7.generate());
        variant.setPostId(published.getId());
        variant.setChannelId(channel.getId());
        variant.setNetwork("ok");
        variant.setContent(Map.of("text", "done"));
        variant.setCreatedAt(Instant.now());
        variant.setUpdatedAt(Instant.now());
        postVariantRepository.save(variant);

        PublicationEntity publication = new PublicationEntity();
        publication.setId(UuidV7.generate());
        publication.setRunAt(publishedAt);
        publication.setWorkspaceId(workspaceId);
        publication.setPostId(published.getId());
        publication.setVariantId(variant.getId());
        publication.setChannelId(channel.getId());
        publication.setNetwork("ok");
        publication.setIdempotencyKey("cal-pub-" + UUID.randomUUID());
        publication.setState("succeeded");
        publication.setPublishedAt(publishedAt);
        publication.setCreatedAt(Instant.now());
        publicationRepository.save(publication);

        mockMvc.perform(get("/api/v1/calendar")
                        .header("Authorization", bearer(token))
                        .param("workspaceId", workspaceId.toString())
                        .param("from", "2026-12-10T00:00:00Z")
                        .param("to", "2026-12-11T00:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(published.getId().toString()))
                .andExpect(jsonPath("$[0].status").value("published"))
                .andExpect(jsonPath("$[0].scheduledAt").value("2026-12-10T09:30:00Z"))
                .andExpect(jsonPath("$[0].publishedAt").value("2026-12-10T09:30:00Z"))
                .andExpect(jsonPath("$[0].channelTitles[0]").value("Test ok"))
                .andExpect(jsonPath("$[0].ad").value(true));

        mockMvc.perform(get("/api/v1/calendar")
                        .header("Authorization", bearer(token))
                        .param("workspaceId", workspaceId.toString())
                        .param("from", "2026-12-10T00:00:00Z")
                        .param("to", "2026-12-11T00:00:00Z")
                        .param("ad", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());
    }

    @Test
    @DisplayName("Idempotency-Key replays same create; different body → 409")
    void createIdempotency() throws Exception {
        String token = registerVerifyLogin("posts-id-" + UUID.randomUUID() + "@example.com", "Owner Id");
        UUID workspaceId = firstWorkspaceId(token);
        ChannelEntity channel = seedChannel(workspaceId, "tg");
        String key = "post-create-" + UUID.randomUUID();

        Map<String, Object> body = Map.of(
                "workspaceId",
                workspaceId.toString(),
                "title",
                "Idempotent",
                "baseContent",
                Map.of("text", "once"),
                "ad",
                false,
                "variants",
                List.of(Map.of(
                        "channelId", channel.getId().toString(), "network", "tg", "content", Map.of("text", "once"))));

        JsonNode first = readJson(mockMvc.perform(post("/api/v1/posts")
                        .with(csrf())
                        .header("Authorization", bearer(token))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated())
                .andReturn());

        JsonNode second = readJson(mockMvc.perform(post("/api/v1/posts")
                        .with(csrf())
                        .header("Authorization", bearer(token))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated())
                .andReturn());
        assertThat(second.get("id").asText()).isEqualTo(first.get("id").asText());

        Map<String, Object> other = Map.of(
                "workspaceId",
                workspaceId.toString(),
                "title",
                "Different",
                "baseContent",
                Map.of("text", "twice"),
                "ad",
                false,
                "variants",
                List.of());
        mockMvc.perform(post("/api/v1/posts")
                        .with(csrf())
                        .header("Authorization", bearer(token))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(other)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("idempotency_conflict"));
    }

    @Test
    @DisplayName("publish-now queues a scheduled post and rejects other statuses")
    void publishNowScheduledPost() throws Exception {
        String token = registerVerifyLogin("posts-now-" + UUID.randomUUID() + "@example.com", "Owner Now");
        UUID workspaceId = firstWorkspaceId(token);
        ChannelEntity channel = seedChannel(workspaceId, "vk");

        JsonNode scheduled = readJson(mockMvc.perform(post("/api/v1/posts")
                        .with(csrf())
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "workspaceId",
                                workspaceId.toString(),
                                "title",
                                "Publish now",
                                "baseContent",
                                Map.of("text", "Сейчас", "mediaIds", List.of()),
                                "scheduledAt",
                                Instant.now().plus(2, ChronoUnit.HOURS).toString(),
                                "variants",
                                List.of(Map.of(
                                        "channelId",
                                        channel.getId().toString(),
                                        "network",
                                        "vk",
                                        "content",
                                        Map.of("text", "Сейчас")))))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("scheduled"))
                .andReturn());
        UUID postId = UUID.fromString(scheduled.get("id").asText());
        int version = scheduled.get("version").asInt();

        JsonNode published = readJson(mockMvc.perform(post("/api/v1/posts/" + postId + "/publish-now")
                        .with(csrf())
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("version", version))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("scheduled"))
                .andReturn());
        Instant scheduledAt = Instant.parse(published.get("scheduledAt").asText());
        assertThat(scheduledAt).isBefore(Instant.now().plus(2, ChronoUnit.MINUTES));
        assertThat(publicationRepository.findByPostId(postId)).isNotEmpty();

        JsonNode draft = readJson(mockMvc.perform(post("/api/v1/posts")
                        .with(csrf())
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "workspaceId",
                                workspaceId.toString(),
                                "title",
                                "Draft",
                                "baseContent",
                                Map.of("text", "Черновик", "mediaIds", List.of()),
                                "variants",
                                List.of(Map.of(
                                        "channelId",
                                        channel.getId().toString(),
                                        "network",
                                        "vk",
                                        "content",
                                        Map.of("text", "Черновик")))))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("draft"))
                .andReturn());

        mockMvc.perform(post("/api/v1/posts/" + draft.get("id").asText() + "/publish-now")
                        .with(csrf())
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("version", draft.get("version").asInt()))))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("publish-now reschedules only the targeted post; sibling scheduled posts stay in the future")
    void publishNowDoesNotTouchOtherScheduledPosts() throws Exception {
        String token = registerVerifyLogin("posts-now-iso-" + UUID.randomUUID() + "@example.com", "Owner Now Iso");
        UUID workspaceId = firstWorkspaceId(token);
        ChannelEntity channel = seedChannel(workspaceId, "vk");

        Instant firstAt = Instant.now().plus(2, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
        Instant secondAt = Instant.now().plus(3, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
        Instant thirdAt = Instant.now().plus(4, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);

        JsonNode first = createScheduledPost(token, workspaceId, channel, "Target now", firstAt);
        JsonNode second = createScheduledPost(token, workspaceId, channel, "Keep later A", secondAt);
        JsonNode third = createScheduledPost(token, workspaceId, channel, "Keep later B", thirdAt);

        UUID firstId = UUID.fromString(first.get("id").asText());
        UUID secondId = UUID.fromString(second.get("id").asText());
        UUID thirdId = UUID.fromString(third.get("id").asText());

        Instant secondScheduledBefore = Instant.parse(second.get("scheduledAt").asText());
        Instant thirdScheduledBefore = Instant.parse(third.get("scheduledAt").asText());
        int secondVersionBefore = second.get("version").asInt();
        int thirdVersionBefore = third.get("version").asInt();
        List<PublicationEntity> secondPubsBefore = publicationRepository.findByPostId(secondId);
        List<PublicationEntity> thirdPubsBefore = publicationRepository.findByPostId(thirdId);
        assertThat(secondPubsBefore).isNotEmpty();
        assertThat(thirdPubsBefore).isNotEmpty();
        Instant secondRunBefore = secondPubsBefore.getFirst().getRunAt();
        Instant thirdRunBefore = thirdPubsBefore.getFirst().getRunAt();
        String secondStateBefore = secondPubsBefore.getFirst().getState();
        String thirdStateBefore = thirdPubsBefore.getFirst().getState();

        JsonNode published = readJson(mockMvc.perform(post("/api/v1/posts/" + firstId + "/publish-now")
                        .with(csrf())
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("version", first.get("version").asInt()))))
                .andExpect(status().isOk())
                .andReturn());

        Instant publishedAt = Instant.parse(published.get("scheduledAt").asText());
        assertThat(publishedAt).isBefore(Instant.now().plus(2, ChronoUnit.MINUTES));
        assertThat(publicationRepository.findByPostId(firstId))
                .filteredOn(pub -> "pending".equals(pub.getState()) || "queued".equals(pub.getState()))
                .isNotEmpty()
                .allMatch(pub -> pub.getRunAt().isBefore(Instant.now().plus(2, ChronoUnit.MINUTES)));

        JsonNode secondAfter =
                readJson(mockMvc.perform(get("/api/v1/posts/" + secondId).header("Authorization", bearer(token)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.status").value("scheduled"))
                        .andReturn());
        JsonNode thirdAfter =
                readJson(mockMvc.perform(get("/api/v1/posts/" + thirdId).header("Authorization", bearer(token)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.status").value("scheduled"))
                        .andReturn());

        assertThat(Instant.parse(secondAfter.get("scheduledAt").asText())).isEqualTo(secondScheduledBefore);
        assertThat(Instant.parse(thirdAfter.get("scheduledAt").asText())).isEqualTo(thirdScheduledBefore);
        assertThat(secondAfter.get("version").asInt()).isEqualTo(secondVersionBefore);
        assertThat(thirdAfter.get("version").asInt()).isEqualTo(thirdVersionBefore);

        List<PublicationEntity> secondPubsAfter = publicationRepository.findByPostId(secondId);
        List<PublicationEntity> thirdPubsAfter = publicationRepository.findByPostId(thirdId);
        assertThat(secondPubsAfter).hasSize(secondPubsBefore.size());
        assertThat(thirdPubsAfter).hasSize(thirdPubsBefore.size());
        assertThat(secondPubsAfter.getFirst().getRunAt()).isEqualTo(secondRunBefore);
        assertThat(thirdPubsAfter.getFirst().getRunAt()).isEqualTo(thirdRunBefore);
        assertThat(secondPubsAfter.getFirst().getState()).isEqualTo(secondStateBefore);
        assertThat(thirdPubsAfter.getFirst().getState()).isEqualTo(thirdStateBefore);
        assertThat(secondPubsAfter.getFirst().getRunAt()).isAfter(Instant.now().plus(1, ChronoUnit.HOURS));
        assertThat(thirdPubsAfter.getFirst().getRunAt()).isAfter(Instant.now().plus(1, ChronoUnit.HOURS));

        List<PublicationDispatchRow> claimed =
                publicationDispatcherJdbc.claimDue(50, Duration.ofMinutes(10), Duration.ofSeconds(5));
        assertThat(claimed)
                .filteredOn(row -> workspaceId.equals(row.workspaceId()))
                .isNotEmpty()
                .allMatch(row -> firstId.equals(row.postId()));
        assertThat(publicationRepository.findByPostId(secondId).getFirst().getState())
                .isEqualTo("pending");
        assertThat(publicationRepository.findByPostId(thirdId).getFirst().getState())
                .isEqualTo("pending");
        assertThat(publicationRepository.findByPostId(secondId).getFirst().getRunAt())
                .isEqualTo(secondRunBefore);
        assertThat(publicationRepository.findByPostId(thirdId).getFirst().getRunAt())
                .isEqualTo(thirdRunBefore);
    }

    @Test
    @DisplayName("editor publish-now path updates then publish-now only the targeted scheduled post")
    void editorPublishNowDoesNotTouchOtherScheduledPosts() throws Exception {
        String token = registerVerifyLogin("posts-now-edit-" + UUID.randomUUID() + "@example.com", "Owner Now Edit");
        UUID workspaceId = firstWorkspaceId(token);
        ChannelEntity channel = seedChannel(workspaceId, "vk");

        Instant firstAt = Instant.now().plus(2, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
        Instant secondAt = Instant.now().plus(5, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
        JsonNode first = createScheduledPost(token, workspaceId, channel, "Edit target", firstAt);
        JsonNode second = createScheduledPost(token, workspaceId, channel, "Edit sibling", secondAt);
        UUID firstId = UUID.fromString(first.get("id").asText());
        UUID secondId = UUID.fromString(second.get("id").asText());
        Instant secondScheduledBefore = Instant.parse(second.get("scheduledAt").asText());
        Instant secondRunBefore =
                publicationRepository.findByPostId(secondId).getFirst().getRunAt();

        JsonNode updated =
                readJson(mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                                        "/api/v1/posts/" + firstId)
                                .with(csrf())
                                .header("Authorization", bearer(token))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of(
                                        "title",
                                        "Edit target",
                                        "baseContent",
                                        Map.of("text", "Edit target", "mediaIds", List.of()),
                                        "scheduledAt",
                                        Instant.now().toString(),
                                        "timezone",
                                        "Europe/Moscow",
                                        "recurrence",
                                        Map.of("freq", "once", "interval", 1),
                                        "variants",
                                        List.of(Map.of(
                                                "channelId",
                                                channel.getId().toString(),
                                                "network",
                                                "vk",
                                                "content",
                                                Map.of("text", "Edit target"))),
                                        "version",
                                        first.get("version").asInt()))))
                        .andExpect(status().isOk())
                        .andReturn());

        mockMvc.perform(post("/api/v1/posts/" + firstId + "/publish-now")
                        .with(csrf())
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("version", updated.get("version").asInt()))))
                .andExpect(status().isOk());

        JsonNode secondAfter =
                readJson(mockMvc.perform(get("/api/v1/posts/" + secondId).header("Authorization", bearer(token)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.status").value("scheduled"))
                        .andReturn());
        assertThat(Instant.parse(secondAfter.get("scheduledAt").asText())).isEqualTo(secondScheduledBefore);
        PublicationEntity siblingPub =
                publicationRepository.findByPostId(secondId).getFirst();
        assertThat(siblingPub.getRunAt()).isEqualTo(secondRunBefore);
        assertThat(siblingPub.getState()).isEqualTo("pending");
        assertThat(siblingPub.getRunAt()).isAfter(Instant.now().plus(1, ChronoUnit.HOURS));

        List<PublicationDispatchRow> claimed =
                publicationDispatcherJdbc.claimDue(50, Duration.ofMinutes(10), Duration.ofSeconds(5));
        assertThat(claimed)
                .filteredOn(row -> workspaceId.equals(row.workspaceId()))
                .isNotEmpty()
                .allMatch(row -> firstId.equals(row.postId()));
        assertThat(publicationRepository.findByPostId(secondId).getFirst().getState())
                .isEqualTo("pending");
        assertThat(publicationRepository.findByPostId(secondId).getFirst().getRunAt())
                .isEqualTo(secondRunBefore);
    }

    @Test
    @DisplayName("publish-now leaves sibling posts scheduled for the same future instant untouched")
    void publishNowDoesNotTouchSiblingsWithSameScheduledAt() throws Exception {
        String token = registerVerifyLogin("posts-now-same-" + UUID.randomUUID() + "@example.com", "Owner Now Same");
        UUID workspaceId = firstWorkspaceId(token);
        ChannelEntity channel = seedChannel(workspaceId, "vk");

        Instant sameAt = Instant.now().plus(3, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
        JsonNode first = createScheduledPost(token, workspaceId, channel, "Same slot target", sameAt);
        JsonNode second = createScheduledPost(token, workspaceId, channel, "Same slot sibling", sameAt);
        UUID firstId = UUID.fromString(first.get("id").asText());
        UUID secondId = UUID.fromString(second.get("id").asText());
        Instant siblingRunBefore =
                publicationRepository.findByPostId(secondId).getFirst().getRunAt();
        int siblingVersion = second.get("version").asInt();

        mockMvc.perform(post("/api/v1/posts/" + firstId + "/publish-now")
                        .with(csrf())
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("version", first.get("version").asInt()))))
                .andExpect(status().isOk());

        JsonNode siblingAfter =
                readJson(mockMvc.perform(get("/api/v1/posts/" + secondId).header("Authorization", bearer(token)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.status").value("scheduled"))
                        .andReturn());
        assertThat(siblingAfter.get("version").asInt()).isEqualTo(siblingVersion);
        assertThat(Instant.parse(siblingAfter.get("scheduledAt").asText()))
                .isEqualTo(Instant.parse(second.get("scheduledAt").asText()));
        PublicationEntity siblingPub =
                publicationRepository.findByPostId(secondId).getFirst();
        assertThat(siblingPub.getRunAt()).isEqualTo(siblingRunBefore);
        assertThat(siblingPub.getState()).isEqualTo("pending");

        JsonNode scheduledList = readJson(mockMvc.perform(get("/api/v1/posts")
                        .header("Authorization", bearer(token))
                        .param("workspaceId", workspaceId.toString())
                        .param("status", "scheduled"))
                .andExpect(status().isOk())
                .andReturn());
        assertThat(scheduledList.get("items").findValuesAsText("id")).contains(secondId.toString());
    }

    @Test
    @DisplayName("publish-now and dispatch ignore sibling slots whose next_attempt_at is already due")
    void publishNowDoesNotDispatchFutureSiblingsWithDueNextAttemptAt() throws Exception {
        String token = registerVerifyLogin("posts-now-due-" + UUID.randomUUID() + "@example.com", "Owner Now Due");
        UUID workspaceId = firstWorkspaceId(token);
        ChannelEntity channel = seedChannel(workspaceId, "vk");

        Instant firstAt = Instant.now().plus(2, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
        Instant secondAt = Instant.now().plus(4, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
        Instant thirdAt = Instant.now().plus(6, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
        JsonNode first = createScheduledPost(token, workspaceId, channel, "Due target", firstAt);
        JsonNode second = createScheduledPost(token, workspaceId, channel, "Due sibling A", secondAt);
        JsonNode third = createScheduledPost(token, workspaceId, channel, "Due sibling B", thirdAt);
        UUID firstId = UUID.fromString(first.get("id").asText());
        UUID secondId = UUID.fromString(second.get("id").asText());
        UUID thirdId = UUID.fromString(third.get("id").asText());

        Instant dueAttempt = Instant.now().minusSeconds(5);
        for (UUID siblingId : List.of(secondId, thirdId)) {
            for (PublicationEntity pub : publicationRepository.findByPostId(siblingId)) {
                pub.setNextAttemptAt(dueAttempt);
                publicationRepository.save(pub);
            }
        }
        Instant secondRunBefore =
                publicationRepository.findByPostId(secondId).getFirst().getRunAt();
        Instant thirdRunBefore =
                publicationRepository.findByPostId(thirdId).getFirst().getRunAt();

        mockMvc.perform(post("/api/v1/posts/" + firstId + "/publish-now")
                        .with(csrf())
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("version", first.get("version").asInt()))))
                .andExpect(status().isOk());

        List<PublicationDispatchRow> claimed =
                publicationDispatcherJdbc.claimDue(50, Duration.ofMinutes(10), Duration.ofSeconds(5));
        assertThat(claimed)
                .filteredOn(row -> workspaceId.equals(row.workspaceId()))
                .isNotEmpty()
                .allMatch(row -> firstId.equals(row.postId()));

        PublicationEntity secondPub =
                publicationRepository.findByPostId(secondId).getFirst();
        PublicationEntity thirdPub = publicationRepository.findByPostId(thirdId).getFirst();
        assertThat(secondPub.getState()).isEqualTo("pending");
        assertThat(thirdPub.getState()).isEqualTo("pending");
        assertThat(secondPub.getRunAt()).isEqualTo(secondRunBefore);
        assertThat(thirdPub.getRunAt()).isEqualTo(thirdRunBefore);
        assertThat(secondPub.getRunAt()).isAfter(Instant.now().plus(1, ChronoUnit.HOURS));
        assertThat(thirdPub.getRunAt()).isAfter(Instant.now().plus(1, ChronoUnit.HOURS));
    }

    @Test
    @DisplayName("Tenant isolation: foreign post/calendar → 404")
    void tenantIsolation() throws Exception {
        String tokenA = registerVerifyLogin("posts-ta-" + UUID.randomUUID() + "@example.com", "Owner A");
        String tokenB = registerVerifyLogin("posts-tb-" + UUID.randomUUID() + "@example.com", "Owner B");
        UUID wsA = firstWorkspaceId(tokenA);
        UUID wsB = firstWorkspaceId(tokenB);
        ChannelEntity channelA = seedChannel(wsA, "ok");

        JsonNode created = readJson(mockMvc.perform(post("/api/v1/posts")
                        .with(csrf())
                        .header("Authorization", bearer(tokenA))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "workspaceId",
                                wsA.toString(),
                                "title",
                                "Secret",
                                "baseContent",
                                Map.of("text", "private"),
                                "scheduledAt",
                                "2026-12-01T09:00:00Z",
                                "variants",
                                List.of(Map.of(
                                        "channelId",
                                        channelA.getId().toString(),
                                        "network",
                                        "ok",
                                        "content",
                                        Map.of("text", "private")))))))
                .andExpect(status().isCreated())
                .andReturn());
        UUID postId = UUID.fromString(created.get("id").asText());

        mockMvc.perform(get("/api/v1/posts/" + postId).header("Authorization", bearer(tokenB)))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/calendar")
                        .header("Authorization", bearer(tokenB))
                        .param("workspaceId", wsA.toString())
                        .param("from", "2026-12-01T00:00:00Z")
                        .param("to", "2026-12-02T00:00:00Z"))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/posts")
                        .header("Authorization", bearer(tokenB))
                        .param("workspaceId", wsB.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    @DisplayName("multi-group schedule and publish-now stagger each group by 3–5 minutes")
    void multiGroupPostsStaggerAcrossChannels() throws Exception {
        String token = registerVerifyLogin("posts-stagger-" + UUID.randomUUID() + "@example.com", "Owner Stagger");
        UUID workspaceId = firstWorkspaceId(token);
        ChannelEntity first = seedChannel(workspaceId, "vk");
        ChannelEntity second = seedChannel(workspaceId, "vk");
        ChannelEntity third = seedChannel(workspaceId, "vk");
        Instant scheduledAt = Instant.now().plus(3, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);

        JsonNode created = readJson(mockMvc.perform(post("/api/v1/posts")
                        .with(csrf())
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "workspaceId",
                                workspaceId.toString(),
                                "title",
                                "Stagger schedule",
                                "baseContent",
                                Map.of("text", "В три группы", "mediaIds", List.of()),
                                "scheduledAt",
                                scheduledAt.toString(),
                                "variants",
                                List.of(
                                        variant(first, "В три группы"),
                                        variant(second, "В три группы"),
                                        variant(third, "В три группы"))))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("scheduled"))
                .andReturn());

        List<PostEntity> scheduled = postsTitled(workspaceId, "Stagger schedule");
        assertThat(scheduled).hasSize(3);
        assertThat(scheduled)
                .allMatch(
                        post -> postVariantRepository.findByPostId(post.getId()).size() == 1);
        assertStaggered(scheduled, scheduledAt);
        assertThat(UUID.fromString(created.get("id").asText()))
                .isIn(scheduled.stream().map(PostEntity::getId).toList());

        Instant beforeNow = Instant.now();
        mockMvc.perform(post("/api/v1/posts")
                        .with(csrf())
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "workspaceId",
                                workspaceId.toString(),
                                "title",
                                "Stagger now",
                                "baseContent",
                                Map.of("text", "Сейчас в группы", "mediaIds", List.of()),
                                "scheduledAt",
                                beforeNow.toString(),
                                "variants",
                                List.of(variant(first, "Сейчас в группы"), variant(second, "Сейчас в группы"))))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("scheduled"));
        List<PostEntity> immediate = postsTitled(workspaceId, "Stagger now");
        assertThat(immediate).hasSize(2);
        List<Instant> nowTimes =
                immediate.stream().map(PostEntity::getScheduledAt).sorted().toList();
        assertThat(nowTimes.getFirst()).isAfterOrEqualTo(beforeNow.minusSeconds(5));
        assertThat(nowTimes.getFirst()).isBefore(beforeNow.plus(2, ChronoUnit.MINUTES));
        assertThat(Duration.between(nowTimes.get(0), nowTimes.get(1)).toMinutes())
                .isBetween(3L, 5L);

        PostEntity legacy = new PostEntity();
        legacy.setId(UuidV7.generate());
        legacy.setWorkspaceId(workspaceId);
        legacy.setTitle("Stagger publish now");
        legacy.setBaseContent(Map.of("text", "legacy"));
        legacy.setStatus("scheduled");
        legacy.setScheduledAt(Instant.now().plus(5, ChronoUnit.HOURS));
        legacy.setTimezone("Europe/Moscow");
        legacy.setSourceType("manual");
        legacy.setCreatedAt(Instant.now());
        legacy.setUpdatedAt(Instant.now());
        postRepository.saveAndFlush(legacy);
        saveVariant(legacy.getId(), first);
        saveVariant(legacy.getId(), second);
        PostEntity storedLegacy = postRepository.findById(legacy.getId()).orElseThrow();
        Instant beforePublish = Instant.now();
        mockMvc.perform(post("/api/v1/posts/" + legacy.getId() + "/publish-now")
                        .with(csrf())
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("version", storedLegacy.getVersion()))))
                .andExpect(status().isOk());
        List<PostEntity> afterNow = postsTitled(workspaceId, "Stagger publish now");
        assertThat(afterNow).hasSize(2);
        List<Instant> publishTimes =
                afterNow.stream().map(PostEntity::getScheduledAt).sorted().toList();
        assertThat(publishTimes.getFirst()).isAfterOrEqualTo(beforePublish.minusSeconds(5));
        assertThat(publishTimes.getFirst()).isBefore(beforePublish.plus(2, ChronoUnit.MINUTES));
        assertThat(Duration.between(publishTimes.get(0), publishTimes.get(1)).toMinutes())
                .isBetween(3L, 5L);
    }

    private void saveVariant(UUID postId, ChannelEntity channel) {
        PostVariantEntity variant = new PostVariantEntity();
        variant.setId(UuidV7.generate());
        variant.setPostId(postId);
        variant.setChannelId(channel.getId());
        variant.setNetwork(channel.getNetwork());
        variant.setContent(Map.of("text", "legacy"));
        variant.setCreatedAt(Instant.now());
        variant.setUpdatedAt(Instant.now());
        postVariantRepository.save(variant);
    }

    private static Map<String, Object> variant(ChannelEntity channel, String text) {
        return Map.of("channelId", channel.getId().toString(), "network", "vk", "content", Map.of("text", text));
    }

    private List<PostEntity> postsTitled(UUID workspaceId, String title) {
        return postRepository.findAll().stream()
                .filter(post -> workspaceId.equals(post.getWorkspaceId()) && title.equals(post.getTitle()))
                .toList();
    }

    private void assertStaggered(List<PostEntity> posts, Instant base) {
        List<Instant> times =
                posts.stream().map(PostEntity::getScheduledAt).sorted().toList();
        assertThat(times.getFirst()).isEqualTo(base);
        for (int i = 1; i < times.size(); i++) {
            long gap = Duration.between(times.get(i - 1), times.get(i)).toMinutes();
            assertThat(gap).isBetween(3L, 5L);
            Instant slot = times.get(i);
            UUID postId = posts.stream()
                    .filter(post -> slot.equals(post.getScheduledAt()))
                    .findFirst()
                    .orElseThrow()
                    .getId();
            assertThat(publicationRepository.findByPostId(postId))
                    .extracting(PublicationEntity::getRunAt)
                    .containsExactly(times.get(i));
        }
    }

    private JsonNode createScheduledPost(
            String token, UUID workspaceId, ChannelEntity channel, String title, Instant scheduledAt) throws Exception {
        return readJson(mockMvc.perform(post("/api/v1/posts")
                        .with(csrf())
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "workspaceId",
                                workspaceId.toString(),
                                "title",
                                title,
                                "baseContent",
                                Map.of("text", title, "mediaIds", List.of()),
                                "scheduledAt",
                                scheduledAt.toString(),
                                "variants",
                                List.of(Map.of(
                                        "channelId",
                                        channel.getId().toString(),
                                        "network",
                                        "vk",
                                        "content",
                                        Map.of("text", title)))))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("scheduled"))
                .andReturn());
    }

    private ChannelEntity seedChannel(UUID workspaceId, String network) {
        ChannelEntity channel = new ChannelEntity();
        channel.setId(UuidV7.generate());
        channel.setWorkspaceId(workspaceId);
        channel.setNetwork(network);
        channel.setExternalId("ext-" + UUID.randomUUID());
        channel.setType("group");
        channel.setTitle("Test " + network);
        channel.setStatus("active");
        channel.setTimezone("Europe/Moscow");
        channel.setCreatedAt(Instant.now());
        channel.setUpdatedAt(Instant.now());
        return channelRepository.save(channel);
    }

    private String registerVerifyLogin(String email, String name) throws Exception {
        mockMvc.perform(post("/api/v1/auth/register")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", email,
                                "password", "Password1!Password1!",
                                "name", name))))
                .andExpect(status().isCreated());
        String verifyToken = mailSender.messages().stream()
                .filter(m -> m.to().equalsIgnoreCase(email))
                .reduce((a, b) -> b)
                .map(m -> {
                    Matcher matcher = TOKEN_IN_BODY.matcher(m.body());
                    assertThat(matcher.find()).isTrue();
                    return matcher.group(1);
                })
                .orElseThrow(() -> new AssertionError("No mail for " + email));
        mockMvc.perform(post("/api/v1/auth/email/verify")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("token", verifyToken))))
                .andExpect(status().isOk());
        MvcResult login = mockMvc.perform(post("/api/v1/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("email", email, "password", "Password1!Password1!"))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper
                .readTree(login.getResponse().getContentAsString())
                .get("accessToken")
                .asText();
    }

    private UUID firstWorkspaceId(String token) throws Exception {
        JsonNode list = readJson(mockMvc.perform(get("/api/v1/workspaces").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andReturn());
        return UUID.fromString(list.get("items").get(0).get("id").asText());
    }

    private JsonNode readJson(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }
}
