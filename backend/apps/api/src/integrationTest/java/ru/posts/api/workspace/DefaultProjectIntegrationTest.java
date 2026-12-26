package ru.posts.api.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
import ru.posts.api.web.dto.common.CursorPage;
import ru.posts.persistence.entity.ProjectEntity;
import ru.posts.persistence.entity.UserEntity;
import ru.posts.persistence.repository.ProjectRepository;
import ru.posts.persistence.repository.UserRepository;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@ActiveProfiles("test")
class DefaultProjectIntegrationTest {

    private static final Pattern TOKEN_IN_BODY = Pattern.compile("token=([A-Za-z0-9_-]+)");

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("posts")
            .withUsername("posts")
            .withPassword("posts");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private LoggingAuthMailSender mailSender;

    @Autowired
    private ProjectRepository projectRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ProjectService projectService;

    @BeforeEach
    void setUp() {
        mailSender.clear();
    }

    @Test
    @DisplayName("Personal workspace and a newly created workspace both start with the default project")
    void createsDefaultProjectWithWorkspace() throws Exception {
        String email = "default-project-" + UUID.randomUUID() + "@example.com";
        String token = registerVerifyLogin(email, "Owner");
        UUID personalId = firstWorkspaceId(token);

        JsonNode personalProjects = listProjects(token, personalId);
        assertThat(personalProjects.get("items")).hasSize(1);
        assertThat(personalProjects.get("items").get(0).get("name").asText())
                .isEqualTo(DefaultProjectEnsurer.DEFAULT_NAME);

        JsonNode created = readJson(mockMvc.perform(post("/api/v1/workspaces")
                        .with(csrf())
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("name", "Клиентский WS"))))
                .andExpect(status().isCreated())
                .andReturn());
        UUID secondId = UUID.fromString(created.get("id").asText());
        JsonNode secondProjects = listProjects(token, secondId);
        assertThat(secondProjects.get("items")).hasSize(1);
        assertThat(secondProjects.get("items").get(0).get("name").asText())
                .isEqualTo(DefaultProjectEnsurer.DEFAULT_NAME);
    }

    @Test
    @DisplayName("Listing projects lazily creates one default project for a workspace that has none")
    void listCreatesDefaultProjectWhenWorkspaceHasNone() throws Exception {
        String email = "lazy-project-" + UUID.randomUUID() + "@example.com";
        String token = registerVerifyLogin(email, "Owner");
        UUID workspaceId = firstWorkspaceId(token);
        deleteAllProjects(workspaceId);
        assertThat(projectRepository.findByWorkspaceIdAndDeletedAtIsNull(workspaceId))
                .isEmpty();

        JsonNode first = listProjects(token, workspaceId);
        assertThat(first.get("items")).hasSize(1);
        assertThat(first.get("items").get(0).get("name").asText()).isEqualTo(DefaultProjectEnsurer.DEFAULT_NAME);
        String createdId = first.get("items").get(0).get("id").asText();

        JsonNode second = listProjects(token, workspaceId);
        assertThat(second.get("items")).hasSize(1);
        assertThat(second.get("items").get(0).get("id").asText()).isEqualTo(createdId);
    }

    @Test
    @DisplayName("Concurrent project lists create only one default project")
    void concurrentListCreatesSingleDefaultProject() throws Exception {
        String email = "race-project-" + UUID.randomUUID() + "@example.com";
        registerVerifyLogin(email, "Owner");
        UserEntity user = userRepository.findByEmailIgnoreCase(email).orElseThrow();
        UUID workspaceId = firstWorkspaceId(login(email));
        deleteAllProjects(workspaceId);

        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<Integer>> tasks = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                tasks.add(() -> projectService
                        .list(user.getId(), workspaceId, new CursorPage.Params(null, 20))
                        .items()
                        .size());
            }
            for (Future<Integer> future : pool.invokeAll(tasks)) {
                assertThat(future.get()).isEqualTo(1);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(projectRepository.findByWorkspaceIdAndDeletedAtIsNull(workspaceId))
                .hasSize(1);
        assertThat(projectRepository
                        .findByWorkspaceIdAndDeletedAtIsNull(workspaceId)
                        .getFirst()
                        .getName())
                .isEqualTo(DefaultProjectEnsurer.DEFAULT_NAME);
    }

    private void deleteAllProjects(UUID workspaceId) {
        Instant now = Instant.now();
        for (ProjectEntity project : projectRepository.findByWorkspaceIdAndDeletedAtIsNull(workspaceId)) {
            project.setDeletedAt(now);
            project.setUpdatedAt(now);
            projectRepository.save(project);
        }
    }

    private JsonNode listProjects(String token, UUID workspaceId) throws Exception {
        return readJson(mockMvc.perform(
                        get("/api/v1/workspaces/" + workspaceId + "/projects").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andReturn());
    }

    private UUID firstWorkspaceId(String accessToken) throws Exception {
        JsonNode list = readJson(mockMvc.perform(get("/api/v1/workspaces").header("Authorization", bearer(accessToken)))
                .andExpect(status().isOk())
                .andReturn());
        return UUID.fromString(list.get("items").get(0).get("id").asText());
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
        String verifyToken = latestMailToken(email);
        mockMvc.perform(post("/api/v1/auth/email/verify")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("token", verifyToken))))
                .andExpect(status().isOk());
        return login(email);
    }

    private String login(String email) throws Exception {
        JsonNode tokens = readJson(mockMvc.perform(post("/api/v1/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("email", email, "password", "correct-horse-battery"))))
                .andExpect(status().isOk())
                .andReturn());
        return tokens.get("accessToken").asText();
    }

    private String latestMailToken(String email) {
        return mailSender.messages().stream()
                .filter(m -> m.to().equalsIgnoreCase(email))
                .reduce((a, b) -> b)
                .map(m -> {
                    Matcher matcher = TOKEN_IN_BODY.matcher(m.body());
                    assertThat(matcher.find()).isTrue();
                    return matcher.group(1);
                })
                .orElseThrow(() -> new AssertionError("No mail for " + email));
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }

    private JsonNode readJson(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }
}
