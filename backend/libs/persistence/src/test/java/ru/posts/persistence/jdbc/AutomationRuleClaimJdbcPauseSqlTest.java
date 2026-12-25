package ru.posts.persistence.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AutomationRuleClaimJdbcPauseSqlTest {

    @Test
    void claimDueSkipsRulesStillInsideTheVkCooldown() {
        assertThat(AutomationRuleClaimJdbc.CLAIM_DUE)
                .contains("rate_limit_paused_until IS NULL OR rate_limit_paused_until <= :now");
    }

    @Test
    void expiredPauseIsClearedSoPollingCanResume() {
        assertThat(AutomationRuleClaimJdbc.CLEAR_EXPIRED_PAUSES)
                .contains("rate_limit_paused_until <= :now")
                .contains("rate_limit_paused_until = NULL")
                .contains("rate_limit_pause_reason = NULL");
    }
}
