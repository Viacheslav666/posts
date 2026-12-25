package ru.posts.api.config;

import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import ru.posts.api.account.AccountService;
import ru.posts.api.admin.AdminMembersService;
import ru.posts.api.web.dto.account.AccountDtos;

@Configuration
@Profile("openapi")
public class OpenApiAccountStubConfig {

    @Bean
    AccountService accountService() {
        return new AccountService() {
            @Override
            public AccountDtos.Overview overview(UUID userId, UUID workspaceId) {
                return new AccountDtos.Overview(
                        userId,
                        1L,
                        null,
                        "local@posts.test",
                        "Local Dev",
                        false,
                        List.of(),
                        new AccountDtos.Subscription(
                                "trial",
                                "Тестовый режим",
                                null,
                                7,
                                false,
                                "free",
                                "Free",
                                0L,
                                0L,
                                null,
                                null,
                                true,
                                "trial"),
                        "LK1",
                        "http://localhost:3000/register?ref=LK1");
            }

            @Override
            public AccountDtos.Partnership partnership(UUID userId) {
                return new AccountDtos.Partnership("LK1", "http://localhost:3000/register?ref=LK1", 0, 0L, List.of());
            }

            @Override
            public AccountDtos.ActivityPage activity(UUID userId, UUID workspaceId, String cursor, Integer limit) {
                return new AccountDtos.ActivityPage(List.of(), null, false);
            }

            @Override
            public AccountDtos.Subscription setPaidAccess(UUID userId, AccountDtos.PaidAccessRequest request) {
                return overview(userId, request.workspaceId()).subscription();
            }

            @Override
            public void ensureReferralCode(UUID userId) {}

            @Override
            public void attachReferral(UUID referredUserId, String referralCode) {}
        };
    }

    @Bean
    AdminMembersService adminMembersService() {
        return new AdminMembersService(null, null, null, null, null, null, null, null, null, null) {
            @Override
            public AccountDtos.MembersPage listMembers(UUID actorId, String q, String sort, String order) {
                return new AccountDtos.MembersPage(new AccountDtos.MembersKpi(0, 0, 0, 0), List.of(), 0);
            }
        };
    }
}
