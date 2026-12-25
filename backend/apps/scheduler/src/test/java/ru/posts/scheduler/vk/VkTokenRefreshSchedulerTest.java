package ru.posts.scheduler.vk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ru.posts.persistence.entity.SocialAccountEntity;
import ru.posts.persistence.repository.SocialAccountRepository;
import ru.posts.security.oauth.VkIdUserTokenRefresher;

class VkTokenRefreshSchedulerTest {

    @Test
    void refreshesAccountsWhoseTokensExpireWithinFifteenMinutes() {
        SocialAccountRepository accounts = mock(SocialAccountRepository.class);
        VkIdUserTokenRefresher refresher = mock(VkIdUserTokenRefresher.class);
        UUID dueId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-24T12:00:00Z");
        when(accounts.findVkIdsDueForRefresh(now.plusSeconds(15 * 60))).thenReturn(List.of(dueId));
        when(refresher.ensureFresh(dueId)).thenReturn(new SocialAccountEntity());

        VkTokenRefreshScheduler scheduler = new VkTokenRefreshScheduler(accounts, refresher);
        int refreshed = scheduler.refreshDueTokens(now);

        assertThat(refreshed).isEqualTo(1);
        verify(refresher).ensureFresh(dueId);
    }

    @Test
    void skipsWhenNothingIsDue() {
        SocialAccountRepository accounts = mock(SocialAccountRepository.class);
        VkIdUserTokenRefresher refresher = mock(VkIdUserTokenRefresher.class);
        Instant now = Instant.parse("2026-12-24T12:00:00Z");
        when(accounts.findVkIdsDueForRefresh(any())).thenReturn(List.of());

        VkTokenRefreshScheduler scheduler = new VkTokenRefreshScheduler(accounts, refresher);

        assertThat(scheduler.refreshDueTokens(now)).isZero();
        verify(refresher, never()).ensureFresh(any());
    }
}
