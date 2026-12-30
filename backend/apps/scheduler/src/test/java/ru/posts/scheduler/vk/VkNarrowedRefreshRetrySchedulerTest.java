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

class VkNarrowedRefreshRetrySchedulerTest {

    @Test
    void retriesDueAccountsIsolatedSoFailureOnFirstDoesNotBlockSecond() {
        SocialAccountRepository accounts = mock(SocialAccountRepository.class);
        VkIdUserTokenRefresher refresher = mock(VkIdUserTokenRefresher.class);
        UUID failingAccount = UUID.randomUUID();
        UUID healthyAccount = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-30T09:47:00Z");

        when(accounts.findVkIdsDueForRefreshRetry(now)).thenReturn(List.of(failingAccount, healthyAccount));
        when(refresher.ensureFresh(failingAccount)).thenThrow(new IllegalStateException("vk transient error"));
        when(refresher.ensureFresh(healthyAccount)).thenReturn(new SocialAccountEntity());

        VkNarrowedRefreshRetryScheduler scheduler = new VkNarrowedRefreshRetryScheduler(accounts, refresher);
        int attempted = scheduler.retryDueAccounts(now);

        assertThat(attempted).isEqualTo(1);
        verify(refresher).ensureFresh(failingAccount);
        verify(refresher).ensureFresh(healthyAccount);
    }

    @Test
    void skipsWhenNoAccountsAreDueForRetry() {
        SocialAccountRepository accounts = mock(SocialAccountRepository.class);
        VkIdUserTokenRefresher refresher = mock(VkIdUserTokenRefresher.class);
        Instant now = Instant.parse("2026-12-30T09:47:00Z");
        when(accounts.findVkIdsDueForRefreshRetry(now)).thenReturn(List.of());

        VkNarrowedRefreshRetryScheduler scheduler = new VkNarrowedRefreshRetryScheduler(accounts, refresher);

        assertThat(scheduler.retryDueAccounts(now)).isZero();
        verify(refresher, never()).ensureFresh(any());
    }
}
