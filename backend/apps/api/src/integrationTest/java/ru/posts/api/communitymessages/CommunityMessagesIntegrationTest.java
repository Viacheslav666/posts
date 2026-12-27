package ru.posts.api.communitymessages;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import ru.posts.api.auth.mail.LoggingAuthMailSender;
import ru.posts.api.channel.WorkspaceTokenVault;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.testsupport.emulator.SocialEmulatorProcess;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CommunityMessagesIntegrationTest {

    private static final Pattern TOKEN_IN_BODY = Pattern.compile("token=([A-Za-z0-9_-]+)");

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("posts")
            .withUsername("posts")
            .withPassword("posts");

    static SocialEmulatorProcess emulator;

    @DynamicPropertySource
    static void socialProps(DynamicPropertyRegistry registry) {
        try {
            if (emulator == null) {
                System.setProperty("posts.repo.root", findRepoRoot());
                emulator = SocialEmulatorProcess.start();
                Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                    if (emulator != null) {
                        emulator.close();
                    }
                }));
            }
            registry.add("posts.channels.social-base-url", emulator::baseUrl);
            registry.add("posts.channels.vk-api-base-url", emulator::baseUrl);
            registry.add("posts.crypto.kek", () -> "integration-test-kek-material");
        } catch (Exception ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }

    private static String findRepoRoot() {
        java.nio.file.Path dir = java.nio.file.Path.of("").toAbsolutePath();
        for (int i = 0; i < 8; i++) {
            if (java.nio.file.Files.isDirectory(dir.resolve("tests/social-emulator"))
                    && java.nio.file.Files.isDirectory(dir.resolve("backend"))) {
                return dir.toString();
            }
            dir = dir.getParent();
            if (dir == null) {
                break;
            }
        }
        return java.nio.file.Path.of("../..").toAbsolutePath().normalize().toString();
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private LoggingAuthMailSender mailSender;

    @Autowired
    private ChannelRepository channelRepository;

    @Autowired
    private WorkspaceTokenVault tokenVault;

    @BeforeAll
    void ensureEmulator() throws Exception {
        if (emulator == null) {
            emulator = SocialEmulatorProcess.start();
        }
        emulator.reset();
    }

    @AfterAll
    void stopEmulator() {
        if (emulator != null) {
            emulator.close();
            emulator = null;
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        mailSender.clear();
        emulator.reset();
    }

    @Test
    @DisplayName("Community token connects inbox without changing publishing channel tokens")
    void connectInboxLeavesPublishingTokensUntouched() throws Exception {
        Session s = session();
        ChannelEntity channel = new ChannelEntity();
        channel.setWorkspaceId(s.workspaceId);
        channel.setNetwork("vk");
        channel.setExternalId("-2001");
        channel.setType("group");
        channel.setTitle("Brand News");
        channel.setStatus("active");
        byte[] sealedGroup = tokenVault.seal(s.workspaceId, "publishing-group-token");
        channel.setGroupTokenEnc(sealedGroup);
        channelRepository.save(channel);

        mockMvc.perform(post("/api/v1/workspaces/" + s.workspaceId + "/community-messages/communities")
                        .with(csrf())
                        .header("Authorization", bearer(s.token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("accessToken", "vk-access-admin"))))
                .andExpect(status().isBadRequest());

        JsonNode connected = readJson(mockMvc.perform(post("/api/v1/workspaces/" + s.workspaceId
                                + "/community-messages/communities")
                        .with(csrf())
                        .header("Authorization", bearer(s.token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("accessToken", "vk-community-messages"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.vkGroupId").value(501))
                .andExpect(jsonPath("$.title").value("Сообщество Posts"))
                .andReturn());
        String connectionId = connected.get("id").asText();

        ChannelEntity reloaded = channelRepository.findById(channel.getId()).orElseThrow();
        assertThat(reloaded.getGroupTokenEnc()).isEqualTo(sealedGroup);
        assertThat(tokenVault.unseal(s.workspaceId, reloaded.getGroupTokenEnc()))
                .isEqualTo("publishing-group-token");

        mockMvc.perform(get("/api/v1/workspaces/" + s.workspaceId + "/community-messages/communities")
                        .header("Authorization", bearer(s.token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(connectionId));

        JsonNode conversations = readJson(mockMvc.perform(get("/api/v1/workspaces/"
                                + s.workspaceId
                                + "/community-messages/communities/"
                                + connectionId
                                + "/conversations")
                        .header("Authorization", bearer(s.token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray())
                .andReturn());
        assertThat(conversations.get("items").size()).isGreaterThan(0);
        long peerId = conversations.get("items").get(0).get("peerId").asLong();

        mockMvc.perform(get("/api/v1/workspaces/"
                                + s.workspaceId
                                + "/community-messages/communities/"
                                + connectionId
                                + "/conversations/"
                                + peerId
                                + "/messages")
                        .header("Authorization", bearer(s.token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray());

        mockMvc.perform(post("/api/v1/workspaces/"
                                + s.workspaceId
                                + "/community-messages/communities/"
                                + connectionId
                                + "/conversations/"
                                + peerId
                                + "/messages")
                        .with(csrf())
                        .header("Authorization", bearer(s.token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("text", "Ответ из Posts"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.peerId").value(peerId));

        mockMvc.perform(post("/api/v1/workspaces/"
                                + s.workspaceId
                                + "/community-messages/communities/"
                                + connectionId
                                + "/conversations/"
                                + peerId
                                + "/read")
                        .with(csrf())
                        .header("Authorization", bearer(s.token)))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/workspaces/" + s.workspaceId + "/community-messages/oauth/start")
                        .with(csrf())
                        .header("Authorization", bearer(s.token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "redirectUri", "http://localhost:3000/app/" + s.workspaceId + "/messages/callback"))))
                .andExpect(status().isBadRequest());

        JsonNode started =
                readJson(mockMvc.perform(post("/api/v1/workspaces/" + s.workspaceId + "/community-messages/oauth/start")
                                .with(csrf())
                                .header("Authorization", bearer(s.token))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of(
                                        "redirectUri",
                                        "http://localhost:3000/app/" + s.workspaceId + "/messages/callback",
                                        "vkGroupId",
                                        503))))
                        .andExpect(status().isOk())
                        .andReturn());
        assertThat(started.get("authorizationUrl").asText()).contains("group_ids=503");
        assertThat(started.get("authorizationUrl").asText()).doesNotContain("group_ids=501");

        JsonNode batchStarted =
                readJson(mockMvc.perform(post("/api/v1/workspaces/" + s.workspaceId + "/community-messages/oauth/start")
                                .with(csrf())
                                .header("Authorization", bearer(s.token))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of(
                                        "redirectUri",
                                        "http://localhost:3000/app/" + s.workspaceId + "/messages/callback",
                                        "vkGroupIds",
                                        java.util.List.of(501, 503)))))
                        .andExpect(status().isOk())
                        .andReturn());
        assertThat(batchStarted.get("authorizationUrl").asText()).contains("group_ids=501,503");

        mockMvc.perform(post("/api/v1/workspaces/" + s.workspaceId + "/community-messages/oauth/start")
                        .with(csrf())
                        .header("Authorization", bearer(s.token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "redirectUri",
                                "http://localhost:3000/app/" + s.workspaceId + "/messages/callback",
                                "vkGroupIds",
                                java.util.List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16)))))
                .andExpect(status().isBadRequest());

        mockMvc.perform(delete("/api/v1/workspaces/"
                                + s.workspaceId
                                + "/community-messages/communities/"
                                + connectionId)
                        .with(csrf())
                        .header("Authorization", bearer(s.token)))
                .andExpect(status().isOk());

        ChannelEntity afterDisconnect =
                channelRepository.findById(channel.getId()).orElseThrow();
        assertThat(tokenVault.unseal(s.workspaceId, afterDisconnect.getGroupTokenEnc()))
                .isEqualTo("publishing-group-token");
    }

    private Session session() throws Exception {
        String email = "cm-" + UUID.randomUUID() + "@example.com";
        String token = registerVerifyLogin(email, "Inbox Owner");
        UUID workspaceId = firstWorkspaceId(token);
        return new Session(token, workspaceId);
    }

    private String registerVerifyLogin(String email, String name) throws Exception {
        mockMvc.perform(post("/api/v1/auth/register")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", email,
                                "password", "correct-horse-battery",
                                "name", name))))
                .andExpect(status().isCreated());
        String verifyToken = mailSender.messages().stream()
                .filter(m -> m.to().equalsIgnoreCase(email))
                .reduce((a, b) -> b)
                .map(m -> extractToken(m.body()))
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
                                Map.of("email", email, "password", "correct-horse-battery"))))
                .andExpect(status().isOk())
                .andReturn();
        return readJson(login).get("accessToken").asText();
    }

    private UUID firstWorkspaceId(String accessToken) throws Exception {
        JsonNode list = readJson(mockMvc.perform(get("/api/v1/workspaces").header("Authorization", bearer(accessToken)))
                .andExpect(status().isOk())
                .andReturn());
        return UUID.fromString(list.get("items").get(0).get("id").asText());
    }

    private static String extractToken(String body) {
        Matcher matcher = TOKEN_IN_BODY.matcher(body == null ? "" : body);
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }

    private JsonNode readJson(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }

    private record Session(String token, UUID workspaceId) {}
}
