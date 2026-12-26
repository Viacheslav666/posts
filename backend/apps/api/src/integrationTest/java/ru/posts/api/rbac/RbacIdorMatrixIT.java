package ru.posts.api.rbac;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import ru.posts.api.auth.mail.LoggingAuthMailSender;
import ru.posts.api.rbac.RbacHttpProbeSupport.EndpointIds;
import ru.posts.api.rbac.RbacHttpProbeSupport.Scope;
import ru.posts.persistence.repository.AutomationRuleRepository;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.ChannelSetRepository;
import ru.posts.persistence.repository.CrosspostItemRepository;
import ru.posts.persistence.repository.CrosspostRuleRepository;
import ru.posts.persistence.repository.GrabberItemRepository;
import ru.posts.persistence.repository.MediaAssetRepository;
import ru.posts.persistence.repository.PlanRepository;
import ru.posts.persistence.repository.PostRepository;
import ru.posts.persistence.repository.PostVariantRepository;
import ru.posts.persistence.repository.PublicationRepository;
import ru.posts.persistence.repository.WorkspaceRepository;

/**
 * QA-6 TC-IDOR: доступ к ресурсу чужого workspace по ID → 404.
 *
 * <p>Базовый TC-IDOR-01 (workspace CRUD/audit) остаётся в {@code WorkspaceRbacIntegrationTest}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RbacIdorMatrixIT {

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
    private PlanRepository planRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private ChannelRepository channelRepository;

    @Autowired
    private ChannelSetRepository channelSetRepository;

    @Autowired
    private MediaAssetRepository mediaAssetRepository;

    @Autowired
    private PostRepository postRepository;

    @Autowired
    private PostVariantRepository postVariantRepository;

    @Autowired
    private PublicationRepository publicationRepository;

    @Autowired
    private AutomationRuleRepository automationRuleRepository;

    @Autowired
    private GrabberItemRepository grabberItemRepository;

    @Autowired
    private CrosspostRuleRepository crosspostRuleRepository;

    @Autowired
    private CrosspostItemRepository crosspostItemRepository;

    @Autowired
    private ru.posts.persistence.repository.SuggestSettingsRepository suggestSettingsRepository;

    @Autowired
    private ru.posts.persistence.repository.SuggestItemRepository suggestItemRepository;

    @Autowired
    private ru.posts.persistence.repository.SuggestBulkJobRepository suggestBulkJobRepository;

    @Autowired
    private ru.posts.persistence.repository.InvoiceRepository invoiceRepository;

    @Autowired
    private ru.posts.persistence.repository.OrdInvoiceRepository ordInvoiceRepository;

    @Autowired
    private ru.posts.persistence.repository.AntispamRuleRepository antispamRuleRepository;

    @Autowired
    private ru.posts.persistence.repository.AntispamWordListRepository antispamWordListRepository;

    @Autowired
    private ru.posts.persistence.jdbc.AntispamLogJdbc antispamLogJdbc;

    @Autowired
    private ru.posts.persistence.repository.VkContestRepository contestRepository;

    @Autowired
    private ru.posts.persistence.repository.VkCoverConfigRepository vkCoverConfigRepository;

    @Autowired
    private ru.posts.persistence.repository.VkBotConfigRepository vkBotConfigRepository;

    @Autowired
    private ru.posts.persistence.repository.AutopubRuleRepository autopubRuleRepository;

    private RbacHttpProbeSupport probes;
    private EndpointIds ids;

    @BeforeEach
    void setUp() throws Exception {
        if (probes == null) {
            probes = new RbacHttpProbeSupport(
                    mockMvc,
                    objectMapper,
                    mailSender,
                    planRepository,
                    workspaceRepository,
                    channelRepository,
                    channelSetRepository,
                    mediaAssetRepository,
                    postRepository,
                    postVariantRepository,
                    publicationRepository,
                    automationRuleRepository,
                    grabberItemRepository,
                    crosspostRuleRepository,
                    crosspostItemRepository,
                    suggestSettingsRepository,
                    suggestItemRepository,
                    suggestBulkJobRepository,
                    invoiceRepository,
                    ordInvoiceRepository,
                    antispamRuleRepository,
                    antispamWordListRepository,
                    antispamLogJdbc,
                    contestRepository,
                    vkCoverConfigRepository,
                    vkBotConfigRepository,
                    autopubRuleRepository);
        }
        if (ids == null) {
            ids = probes.seedTeamFixture();
        }
    }

    static Stream<Arguments> idorEndpoints() {
        return RbacEndpointMapLoader.loadMatrixEndpoints().stream()
                .filter(RbacIdorMatrixIT::isIdorCandidate)
                .map(Arguments::of);
    }

    private static boolean isIdorCandidate(RbacEndpointMapLoader.Endpoint endpoint) {
        if (endpoint.path().contains("{workspaceId}") || endpoint.query().containsKey("workspaceId")) {
            return true;
        }
        // resource-by-id that must not leak across workspaces
        return endpoint.path().contains("{projectId}")
                || endpoint.path().contains("{channelId}")
                || endpoint.path().contains("{postId}")
                || endpoint.path().contains("{mediaId}")
                || endpoint.path().contains("{publicationId}")
                || endpoint.path().contains("{setId}")
                || endpoint.path().contains("{invitationId}")
                || endpoint.path().contains("{ruleId}")
                || endpoint.path().contains("/autopub/rules/{id}")
                || endpoint.path().contains("{itemId}")
                || endpoint.path().contains("{invoiceId}")
                || endpoint.path().contains("{paymentId}")
                || endpoint.path().contains("{contestId}")
                || (endpoint.path().contains("/contests/") && endpoint.path().contains("{id}"))
                || endpoint.path().contains("{listId}")
                || endpoint.path().contains("{logId}")
                || endpoint.path().contains("{settingsId}")
                || endpoint.path().contains("{jobId}")
                || endpoint.path().startsWith("/api/v1/covers/{")
                // Tenant in JSON body (not path/query).
                || "ordEridCheck".equals(endpoint.operationId())
                || "ordReportsRun".equals(endpoint.operationId())
                || "botsConfigsCreate".equals(endpoint.operationId())
                || "botsConfigsPatch".equals(endpoint.operationId())
                || "botsConfigsDelete".equals(endpoint.operationId())
                || "botsConfigsLogs".equals(endpoint.operationId())
                || "autopubRulesCreate".equals(endpoint.operationId())
                || "autopubRulesList".equals(endpoint.operationId());
    }

    @ParameterizedTest(name = "TC-IDOR {0}")
    @MethodSource("idorEndpoints")
    @DisplayName("TC-IDOR matrix: foreign workspace/resource → 404")
    void foreignResourceIsNotFound(RbacEndpointMapLoader.Endpoint endpoint) throws Exception {
        assumeFalse(
                probes.isNotImplemented(ids, endpoint),
                () -> "skip " + endpoint.operationId() + ": backend returns 501 (not implemented yet)");

        int status = probes.perform(ids.ownerToken(), endpoint, ids, Scope.FOREIGN);
        assertThat(status)
                .as("TC-IDOR %s foreign → 404 (not 403)", endpoint.operationId())
                .isEqualTo(404);
    }

    @org.junit.jupiter.api.Test
    @DisplayName("non-admin cannot list service members")
    void adminMembersForbiddenForNonAdmin() throws Exception {
        int status = probes.performAdminMembers(ids.ownerToken());
        assertThat(status)
                .as("GET /api/v1/admin/members without service admin → 403")
                .isEqualTo(403);
    }
}
