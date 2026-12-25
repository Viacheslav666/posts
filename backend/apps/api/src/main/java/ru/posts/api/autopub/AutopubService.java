package ru.posts.api.autopub;

import java.util.UUID;
import ru.posts.api.web.dto.autopub.AutopubDtos;

public interface AutopubService {

    AutopubDtos.AutopubModuleList listModules();

    AutopubDtos.AutopubPreviewResponse preview(UUID userId, String type, AutopubDtos.AutopubPreviewRequest request);

    AutopubDtos.AutopubRuleList listRules(UUID userId, UUID workspaceId, String moduleType, UUID channelId);

    AutopubDtos.AutopubRuleList createRules(UUID userId, AutopubDtos.AutopubRuleCreate request);

    AutopubDtos.AutopubRule patchRule(UUID userId, UUID ruleId, AutopubDtos.AutopubRulePatch request);

    void deleteRule(UUID userId, UUID ruleId);

    AutopubDtos.AutopubRunResponse runRule(UUID userId, UUID ruleId);
}
