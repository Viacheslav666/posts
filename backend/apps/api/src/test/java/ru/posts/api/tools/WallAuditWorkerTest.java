package ru.posts.api.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.posts.persistence.entity.ChannelEntity;
import ru.posts.persistence.entity.WallAuditJobEntity;
import ru.posts.persistence.repository.ChannelRepository;
import ru.posts.persistence.repository.WallAuditFindingRepository;
import ru.posts.persistence.repository.WallAuditJobRepository;

@ExtendWith(MockitoExtension.class)
class WallAuditWorkerTest {

    @Mock
    WallAuditJobRepository jobRepository;

    @Mock
    WallAuditFindingRepository findingRepository;

    @Mock
    ChannelRepository channelRepository;

    @Mock
    VkToolsTokenResolver tokens;

    @Mock
    VkToolsVkClient vk;

    private WallAuditWorker worker;
    private WallAuditJobEntity job;
    private ChannelEntity channel;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        worker = new WallAuditWorker(
                jobRepository, findingRepository, channelRepository, tokens, vk, new VkToolsProperties());
        channel = new ChannelEntity();
        channel.setId(UUID.fromString("019a0000-1111-7000-8000-000000000001"));
        channel.setExternalId("123");
        channel.setTitle("Новости");
        channel.setType("group");
        channel.setNetwork("vk");
        job = new WallAuditJobEntity();
        job.setId(UUID.fromString("019a0000-2222-7000-8000-000000000001"));
        job.setWorkspaceId(UUID.fromString("019a0000-3333-7000-8000-000000000001"));
        job.setStatus("queued");
        job.setChannelIds(List.of(channel.getId().toString()));
        job.setTriggerWords(List.of("займ"));
        job.setSearchAds(true);
        job.setDailyLimit(100);
        job.setCommunitiesTotal(1);
    }

    @Test
    void savesMatchingPostsAndStopsAtYearOldWall() {
        when(jobRepository.findById(job.getId())).thenReturn(Optional.of(job));
        when(jobRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(channelRepository.findByIdAndDeletedAtIsNull(channel.getId())).thenReturn(Optional.of(channel));
        when(tokens.requireChannelToken(channel))
                .thenReturn(new VkToolsTokenResolver.Token("token", "rate", UUID.randomUUID()));
        when(findingRepository.findByWorkspaceIdAndOwnerIdAndPostId(any(), eq(-123L), eq(10L)))
                .thenReturn(Optional.empty());
        when(findingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ObjectNode response = mapper.createObjectNode();
        ArrayNode items = response.putArray("items");
        ObjectNode fresh = items.addObject();
        fresh.put("id", 10);
        fresh.put("owner_id", -123);
        fresh.put("date", Instant.now().getEpochSecond());
        fresh.put("text", "Быстрый займ");
        ObjectNode old = items.addObject();
        old.put("id", 11);
        old.put("owner_id", -123);
        old.put("date", Instant.now().minusSeconds(400L * 24 * 3600).getEpochSecond());
        old.put("text", "Старый займ");
        when(vk.call(eq("token"), eq("rate"), eq("wall.get"), anyMap())).thenReturn(response);

        worker.processScan(job.getId());

        assertThat(job.getStatus()).isEqualTo("succeeded");
        assertThat(job.getCommunitiesChecked()).isEqualTo(1);
        assertThat(job.getFindingsCount()).isEqualTo(1);
    }

    @Test
    void pausesOnCaptchaWithoutLosingCursor() {
        when(jobRepository.findById(job.getId())).thenReturn(Optional.of(job));
        when(jobRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(channelRepository.findByIdAndDeletedAtIsNull(channel.getId())).thenReturn(Optional.of(channel));
        when(tokens.requireChannelToken(channel))
                .thenReturn(new VkToolsTokenResolver.Token("token", "rate", UUID.randomUUID()));
        when(vk.call(eq("token"), eq("rate"), eq("wall.get"), anyMap()))
                .thenThrow(new VkToolsVkException(VkToolsVkException.CAPTCHA_NEEDED, "wall.get", "captcha"));

        worker.processScan(job.getId());

        assertThat(job.getStatus()).isEqualTo("paused_captcha");
        assertThat(job.getCursorChannelIndex()).isEqualTo(0);
        assertThat(job.getCommunitiesChecked()).isEqualTo(0);
    }
}
