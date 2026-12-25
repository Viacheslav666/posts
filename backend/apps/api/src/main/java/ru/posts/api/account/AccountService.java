package ru.posts.api.account;

import java.util.UUID;
import ru.posts.api.web.dto.account.AccountDtos;

public interface AccountService {

    AccountDtos.Overview overview(UUID userId, UUID workspaceId);

    AccountDtos.Partnership partnership(UUID userId);

    AccountDtos.ActivityPage activity(UUID userId, UUID workspaceId, String cursor, Integer limit);

    AccountDtos.Subscription setPaidAccess(UUID userId, AccountDtos.PaidAccessRequest request);

    void ensureReferralCode(UUID userId);

    void attachReferral(UUID referredUserId, String referralCode);
}
