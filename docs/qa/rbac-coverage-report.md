# Отчёт покрытия роль × эндпоинт (QA-6)

Обновлено: 2026-12-27. Генератор: `docs/qa/generate_rbac_coverage_report.py`.

Источник прав: `docs/product/roles-permissions.yaml`. Карта: `docs/qa/rbac-endpoint-map.yaml`.

## Сводка

| Метрика | Значение |
|---|---|
| OpenAPI operationId | 321 |
| В матрице RBAC | 252 |
| Вне RBAC (auth/me/public) | 69 |
| Роли | 5 |
| Ячейки роль×эндпоинт | 1260 |
| Реализованы (hint) | 251 |
| Stub / 501 (hint) | 1 — HTTP skip до реализации |

## Матрица (ожидание HTTP)

Легенда: **A** = allow (≠401/403), **D** = deny (403). Foreign workspace → **404** (IDOR).
Эндпоинт со статусом stub автоматически skip в IT, пока ответ 501.

| operationId | action | implemented | owner | admin | editor | author | viewer |
|---|---|---||---|---|---|---|---|
| `analyticsPostsGet` | `analytics.view` | stub | A | A | A | A | A |
| `antispamLogRestore` | `automations.moderate` | yes | A | A | A | D | D |
| `antispamRulesGet` | `automations.view` | yes | A | A | A | A | A |
| `antispamRulesPatch` | `automations.manage` | yes | A | A | A | D | D |
| `antispamRulesActivate` | `automations.manage` | yes | A | A | A | D | D |
| `antispamRulesArchive` | `automations.manage` | yes | A | A | A | D | D |
| `antispamRulesPause` | `automations.manage` | yes | A | A | A | D | D |
| `antispamRulesResume` | `automations.manage` | yes | A | A | A | D | D |
| `antispamRulesScan` | `automations.moderate` | yes | A | A | A | D | D |
| `antispamRulesStats` | `automations.view` | yes | A | A | A | A | A |
| `antispamWordListsDelete` | `automations.manage` | yes | A | A | A | D | D |
| `antispamWordListsPatch` | `automations.manage` | yes | A | A | A | D | D |
| `autopubModulesList` | `automations.view` | yes | A | A | A | A | A |
| `autopubModulesPreview` | `automations.view` | yes | A | A | A | A | A |
| `autopubRulesList` | `automations.view` | yes | A | A | A | A | A |
| `autopubRulesCreate` | `automations.manage` | yes | A | A | A | D | D |
| `autopubRulesDelete` | `automations.manage` | yes | A | A | A | D | D |
| `autopubRulesPatch` | `automations.manage` | yes | A | A | A | D | D |
| `autopubRulesRun` | `automations.manage` | yes | A | A | A | D | D |
| `billingGetAutopay` | `billing.view` | yes | A | D | D | D | D |
| `billingUpdateAutopay` | `billing.manage` | yes | A | D | D | D | D |
| `billingCheckout` | `billing.manage` | yes | A | D | D | D | D |
| `billingListInvoices` | `billing.view` | yes | A | D | D | D | D |
| `billingRequestInvoice` | `billing.manage` | yes | A | D | D | D | D |
| `billingInvoiceActPdf` | `billing.view` | yes | A | D | D | D | D |
| `billingInvoicePdf` | `billing.view` | yes | A | D | D | D | D |
| `billingDeletePaymentMethod` | `billing.manage` | yes | A | D | D | D | D |
| `billingGetPaymentMethod` | `billing.view` | yes | A | D | D | D | D |
| `billingListPayments` | `billing.view` | yes | A | D | D | D | D |
| `billingGetPayment` | `billing.view` | yes | A | D | D | D | D |
| `billingCheckPayment` | `billing.view` | yes | A | D | D | D | D |
| `billingChangePlan` | `billing.manage` | yes | A | D | D | D | D |
| `billingApplyPromo` | `billing.apply_promo` | yes | A | D | D | D | D |
| `billingGetSubscription` | `billing.view` | yes | A | D | D | D | D |
| `billingSetAutoRenew` | `billing.manage` | yes | A | D | D | D | D |
| `billingListTransactions` | `billing.view` | yes | A | D | D | D | D |
| `billingStartTrial` | `billing.manage` | yes | A | D | D | D | D |
| `billingGetWallet` | `billing.view` | yes | A | D | D | D | D |
| `botsConfigsList` | `automations.view` | yes | A | A | A | A | A |
| `botsConfigsCreate` | `automations.manage` | yes | A | A | A | D | D |
| `botsConfigsDelete` | `automations.manage` | yes | A | A | A | D | D |
| `botsConfigsPatch` | `automations.manage` | yes | A | A | A | D | D |
| `botsConfigsLogs` | `automations.view` | yes | A | A | A | A | A |
| `botsTypesList` | `automations.view` | yes | A | A | A | A | A |
| `calendarList` | `calendar.view` | yes | A | A | A | A | A |
| `calendarMove` | `calendar.move` | yes | A | A | A | D | D |
| `channelSetsList` | `channel_sets.view` | yes | A | A | A | A | A |
| `channelSetsCreate` | `channel_sets.manage` | yes | A | A | A | D | D |
| `channelSetsDelete` | `channel_sets.manage` | yes | A | A | A | D | D |
| `channelSetsGet` | `channel_sets.view` | yes | A | A | A | A | A |
| `channelSetsUpdate` | `channel_sets.manage` | yes | A | A | A | D | D |
| `channelsList` | `channels.view` | yes | A | A | A | A | A |
| `channelsConnectCallback` | `channels.manage` | yes | A | A | D | D | D |
| `channelsConnectConfirm` | `channels.manage` | yes | A | A | D | D | D |
| `channelsConnectStart` | `channels.manage` | yes | A | A | D | D | D |
| `channelsDelete` | `channels.manage` | yes | A | A | D | D | D |
| `channelsGet` | `channels.view` | yes | A | A | A | A | A |
| `channelsUpdate` | `channels.manage` | yes | A | A | D | D | D |
| `channelsCheck` | `channels.manage` | yes | A | A | D | D | D |
| `channelsDiagnosticsGet` | `channels.view` | yes | A | A | A | A | A |
| `channelsEventSubscriptionGet` | `automations.view` | yes | A | A | A | A | A |
| `channelsEventSubscriptionRepair` | `automations.manage` | yes | A | A | A | D | D |
| `channelsStoryConnectionGet` | `channels.view` | yes | A | A | A | A | A |
| `channelsStoryConnectionStart` | `channels.manage` | yes | A | A | D | D | D |
| `vkToolsCommunityAudit` | `channels.view` | yes | A | A | A | A | A |
| `vkToolsMembersCleanup` | `channels.manage` | yes | A | A | D | D | D |
| `vkToolsMembersPreview` | `channels.view` | yes | A | A | A | A | A |
| `vkToolsPhotoAlbums` | `channels.view` | yes | A | A | A | A | A |
| `vkToolsPhotosDelete` | `channels.manage` | yes | A | A | D | D | D |
| `vkToolsPhotosPreview` | `channels.view` | yes | A | A | A | A | A |
| `vkToolsVideosDelete` | `channels.manage` | yes | A | A | D | D | D |
| `vkToolsVideosPreview` | `channels.view` | yes | A | A | A | A | A |
| `vkToolsWallDelete` | `channels.manage` | yes | A | A | D | D | D |
| `vkToolsWallPreview` | `channels.view` | yes | A | A | A | A | A |
| `contestsList` | `automations.view` | yes | A | A | A | A | A |
| `contestsCreate` | `automations.manage` | yes | A | A | A | D | D |
| `contestsCatalog` | `automations.view` | yes | A | A | A | A | A |
| `contestsPickWinner` | `automations.manage` | yes | A | A | A | D | D |
| `contestsDelete` | `automations.manage` | yes | A | A | A | D | D |
| `contestsPatch` | `automations.manage` | yes | A | A | A | D | D |
| `contestsAttempts` | `automations.view` | yes | A | A | A | A | A |
| `coversList` | `automations.view` | yes | A | A | A | A | A |
| `coversCreate` | `automations.manage` | yes | A | A | A | D | D |
| `coversTemplates` | `automations.view` | yes | A | A | A | A | A |
| `coversDelete` | `automations.manage` | yes | A | A | A | D | D |
| `coversPatch` | `automations.manage` | yes | A | A | A | D | D |
| `coversPreview` | `automations.view` | yes | A | A | A | A | A |
| `coversPublish` | `automations.manage` | yes | A | A | A | D | D |
| `crosspostItemsRetry` | `automations.moderate` | yes | A | A | A | D | D |
| `crosspostRulesGet` | `automations.view` | yes | A | A | A | A | A |
| `crosspostRulesPatch` | `automations.manage` | yes | A | A | A | D | D |
| `crosspostRulesActivate` | `automations.manage` | yes | A | A | A | D | D |
| `crosspostItemsList` | `automations.view` | yes | A | A | A | A | A |
| `crosspostRulesPause` | `automations.manage` | yes | A | A | A | D | D |
| `crosspostRulesPreview` | `automations.view` | yes | A | A | A | A | A |
| `ingestItemsBulk` | `automations.moderate` | yes | A | A | A | D | D |
| `ingestItemsGet` | `automations.view` | yes | A | A | A | A | A |
| `ingestItemsApprove` | `automations.moderate` | yes | A | A | A | D | D |
| `ingestItemsEditAndApprove` | `automations.moderate` | yes | A | A | A | D | D |
| `ingestItemsReject` | `automations.moderate` | yes | A | A | A | D | D |
| `ingestPreview` | `automations.view` | yes | A | A | A | A | A |
| `ingestRulesDelete` | `automations.manage` | yes | A | A | A | D | D |
| `ingestRulesGet` | `automations.view` | yes | A | A | A | A | A |
| `ingestRulesPatch` | `automations.manage` | yes | A | A | A | D | D |
| `ingestRulesActivate` | `automations.manage` | yes | A | A | A | D | D |
| `ingestRulesArchive` | `automations.manage` | yes | A | A | A | D | D |
| `ingestRulesCloneConfig` | `automations.manage` | yes | A | A | A | D | D |
| `ingestItemsList` | `automations.view` | yes | A | A | A | A | A |
| `ingestItemsExport` | `automations.view` | yes | A | A | A | A | A |
| `ingestRulesPause` | `automations.manage` | yes | A | A | A | D | D |
| `ingestRulesRateLimitResume` | `automations.manage` | yes | A | A | A | D | D |
| `ingestRulesRestore` | `automations.manage` | yes | A | A | A | D | D |
| `ingestRulesResume` | `automations.manage` | yes | A | A | A | D | D |
| `ingestRunsList` | `automations.view` | yes | A | A | A | A | A |
| `ingestRulesRun` | `automations.manage` | yes | A | A | A | D | D |
| `invitationsCancel` | `members.invite` | yes | A | A | D | D | D |
| `mediaList` | `media.view` | yes | A | A | A | A | A |
| `mediaListFolders` | `media.view` | yes | A | A | A | A | A |
| `mediaImportUrl` | `media.manage` | yes | A | A | A | A | D |
| `mediaGetQuota` | `media.view` | yes | A | A | A | A | A |
| `mediaCreateUpload` | `media.manage` | yes | A | A | A | A | D |
| `mediaDelete` | `media.manage` | yes | A | A | A | A | D |
| `mediaGet` | `media.view` | yes | A | A | A | A | A |
| `mediaCompleteUpload` | `media.manage` | yes | A | A | A | A | D |
| `mediaPresignPart` | `media.manage` | yes | A | A | A | A | D |
| `notificationSettingsGet` | `notifications.manage_self` | yes | A | A | A | A | A |
| `notificationSettingsUpdate` | `notifications.manage_self` | yes | A | A | A | A | A |
| `notificationTelegramUnlink` | `notifications.manage_self` | yes | A | A | A | A | A |
| `notificationTelegramLinkStart` | `notifications.manage_self` | yes | A | A | A | A | A |
| `notificationWebPushUnsubscribe` | `notifications.manage_self` | yes | A | A | A | A | A |
| `notificationWebPushSubscribe` | `notifications.manage_self` | yes | A | A | A | A | A |
| `notificationsList` | `notifications.manage_self` | yes | A | A | A | A | A |
| `notificationsMarkRead` | `notifications.manage_self` | yes | A | A | A | A | A |
| `ordCreativesList` | `ord.view` | yes | A | A | A | A | A |
| `ordEridCheck` | `ord.view` | yes | A | A | A | A | A |
| `ordInvoicesDelete` | `ord.reports.run` | yes | A | A | D | D | D |
| `ordReportsRun` | `ord.reports.run` | yes | A | A | D | D | D |
| `postsList` | `posts.view` | yes | A | A | A | A | A |
| `postsCreate` | `posts.create` | yes | A | A | A | A | D |
| `postsBatch` | `posts.bulk` | yes | A | A | A | D | D |
| `postsBulk` | `posts.bulk` | yes | A | A | A | D | D |
| `postsPreview` | `posts.view` | yes | A | A | A | A | A |
| `postsRewrite` | `posts.update` | yes | A | A | A | A | D |
| `postsDelete` | `posts.delete` | yes | A | A | A | A | D |
| `postsGet` | `posts.view` | yes | A | A | A | A | A |
| `postsUpdate` | `posts.update` | yes | A | A | A | A | D |
| `postsDuplicate` | `posts.create` | yes | A | A | A | A | D |
| `postsOrdRegister` | `ord.register` | yes | A | A | A | D | D |
| `postsOrdStatus` | `ord.view` | yes | A | A | A | A | A |
| `postsOrdUpdateCreative` | `ord.register` | yes | A | A | A | D | D |
| `postsPause` | `posts.bulk` | yes | A | A | A | D | D |
| `postsListPublications` | `posts.view` | yes | A | A | A | A | A |
| `postsPublishNow` | `posts.schedule` | yes | A | A | A | D | D |
| `postsResume` | `posts.bulk` | yes | A | A | A | D | D |
| `postsSchedule` | `posts.schedule` | yes | A | A | A | D | D |
| `projectsDelete` | `projects.manage` | yes | A | A | D | D | D |
| `projectsGet` | `projects.view` | yes | A | A | A | A | A |
| `projectsUpdate` | `projects.manage` | yes | A | A | D | D | D |
| `projectsSetMembers` | `members.update` | yes | A | A | D | D | D |
| `publicationsList` | `posts.view` | yes | A | A | A | A | A |
| `publicationsGet` | `posts.view` | yes | A | A | A | A | A |
| `publicationsListAttempts` | `posts.view` | yes | A | A | A | A | A |
| `publicationsRetry` | `posts.retry_publish` | yes | A | A | A | D | D |
| `storiesBatch` | `posts.bulk` | yes | A | A | A | D | D |
| `suggestBulkJobGet` | `automations.moderate` | yes | A | A | A | D | D |
| `suggestItemsGet` | `automations.view` | yes | A | A | A | A | A |
| `suggestItemsApprove` | `automations.moderate` | yes | A | A | A | D | D |
| `suggestItemsReject` | `automations.moderate` | yes | A | A | A | D | D |
| `suggestSettingsGet` | `automations.view` | yes | A | A | A | A | A |
| `suggestSettingsPatch` | `automations.manage` | yes | A | A | A | D | D |
| `suggestSettingsActivate` | `automations.manage` | yes | A | A | A | D | D |
| `suggestSettingsCopy` | `automations.manage` | yes | A | A | A | D | D |
| `suggestItemsList` | `automations.view` | yes | A | A | A | A | A |
| `suggestItemsBulk` | `automations.moderate` | yes | A | A | A | D | D |
| `suggestSettingsPause` | `automations.manage` | yes | A | A | A | D | D |
| `suggestSettingsResume` | `automations.manage` | yes | A | A | A | D | D |
| `suggestSettingsSync` | `automations.manage` | yes | A | A | A | D | D |
| `workspacesDelete` | `workspace.delete` | yes | A | D | D | D | D |
| `workspacesGet` | `workspace.view` | yes | A | A | A | A | A |
| `workspacesUpdate` | `workspace.update` | yes | A | A | D | D | D |
| `antispamLogList` | `automations.view` | yes | A | A | A | A | A |
| `antispamWordListsList` | `automations.view` | yes | A | A | A | A | A |
| `antispamWordListsCreate` | `automations.manage` | yes | A | A | A | D | D |
| `workspacesListAudit` | `audit.view` | yes | A | A | D | D | D |
| `communityMessagesCommunitiesList` | `channels.view` | yes | A | A | A | A | A |
| `communityMessagesCommunitiesConnect` | `channels.manage` | yes | A | A | D | D | D |
| `communityMessagesCommunitiesDisconnect` | `channels.manage` | yes | A | A | D | D | D |
| `communityMessagesConversationsList` | `channels.view` | yes | A | A | A | A | A |
| `communityMessagesHistory` | `channels.view` | yes | A | A | A | A | A |
| `communityMessagesSend` | `posts.create` | yes | A | A | A | A | D |
| `communityMessagesMarkRead` | `channels.view` | yes | A | A | A | A | A |
| `communityMessagesOauthCallback` | `channels.manage` | yes | A | A | D | D | D |
| `communityMessagesOauthStart` | `channels.manage` | yes | A | A | D | D | D |
| `invitationsList` | `members.view` | yes | A | A | A | A | A |
| `invitationsCreate` | `members.invite` | yes | A | A | D | D | D |
| `workspaceMembersList` | `members.view` | yes | A | A | A | A | A |
| `workspaceMembersRemove` | `members.remove` | yes | A | A | D | D | D |
| `workspaceMembersUpdate` | `members.update` | yes | A | A | D | D | D |
| `ordConnectionsList` | `ord.view` | yes | A | A | A | A | A |
| `ordConnectionsUpsert` | `ord.connection.manage` | yes | A | A | D | D | D |
| `ordConnectionsTest` | `ord.connection.manage` | yes | A | A | D | D | D |
| `ordContractorsList` | `ord.view` | yes | A | A | A | A | A |
| `ordContractorsCreate` | `ord.contractors.manage` | yes | A | A | A | D | D |
| `ordContractorsGet` | `ord.view` | yes | A | A | A | A | A |
| `ordContractorsUpdate` | `ord.contractors.manage` | yes | A | A | A | D | D |
| `ordContractsList` | `ord.view` | yes | A | A | A | A | A |
| `ordContractsCreate` | `ord.contractors.manage` | yes | A | A | A | D | D |
| `ordDadataPartyLookup` | `ord.view` | yes | A | A | A | A | A |
| `ordInnMemoryList` | `ord.view` | yes | A | A | A | A | A |
| `ordInnMemoryUpsert` | `ord.view` | yes | A | A | A | A | A |
| `ordInnMemoryGet` | `ord.view` | yes | A | A | A | A | A |
| `ordMarkedPostsList` | `ord.view` | yes | A | A | A | A | A |
| `ordReportsList` | `ord.view` | yes | A | A | A | A | A |
| `ordReportsExport` | `ord.view` | yes | A | A | A | A | A |
| `projectsList` | `projects.view` | yes | A | A | A | A | A |
| `projectsCreate` | `projects.manage` | yes | A | A | D | D | D |
| `antispamRulesList` | `automations.view` | yes | A | A | A | A | A |
| `antispamRulesCreate` | `automations.manage` | yes | A | A | A | D | D |
| `crosspostRulesList` | `automations.view` | yes | A | A | A | A | A |
| `crosspostRulesCreate` | `automations.manage` | yes | A | A | A | D | D |
| `ingestRulesList` | `automations.view` | yes | A | A | A | A | A |
| `ingestRulesCreate` | `automations.manage` | yes | A | A | A | D | D |
| `suggestSettingsList` | `automations.view` | yes | A | A | A | A | A |
| `suggestSettingsCreate` | `automations.manage` | yes | A | A | A | D | D |
| `vkToolsGroupsExport` | `channels.view` | yes | A | A | A | A | A |
| `vkToolsGroupsExportFile` | `channels.view` | yes | A | A | A | A | A |
| `vkToolsJobsList` | `channels.view` | yes | A | A | A | A | A |
| `vkToolsJobGet` | `channels.view` | yes | A | A | A | A | A |
| `vkToolsJobCancel` | `channels.manage` | yes | A | A | D | D | D |
| `vkToolsJobResume` | `channels.manage` | yes | A | A | D | D | D |
| `vkToolsResolve` | `channels.view` | yes | A | A | A | A | A |
| `wallAuditCurrent` | `channels.view` | yes | A | A | A | A | A |
| `wallAuditFindings` | `channels.view` | yes | A | A | A | A | A |
| `wallAuditFindingsClear` | `channels.manage` | yes | A | A | D | D | D |
| `wallAuditFindingsClearResults` | `channels.manage` | yes | A | A | D | D | D |
| `wallAuditFindingsDelete` | `channels.manage` | yes | A | A | D | D | D |
| `wallAuditFindingsHide` | `channels.manage` | yes | A | A | D | D | D |
| `wallAuditFindingsHideDeleted` | `channels.manage` | yes | A | A | D | D | D |
| `wallAuditFindingsStopDeletions` | `channels.manage` | yes | A | A | D | D | D |
| `wallAuditGroups` | `channels.view` | yes | A | A | A | A | A |
| `wallAuditGroupsExclude` | `channels.manage` | yes | A | A | D | D | D |
| `wallAuditGroupsInclude` | `channels.manage` | yes | A | A | D | D | D |
| `wallAuditGroupsResetProgress` | `channels.manage` | yes | A | A | D | D | D |
| `wallAuditPause` | `channels.manage` | yes | A | A | D | D | D |
| `wallAuditReset` | `channels.manage` | yes | A | A | D | D | D |
| `wallAuditResume` | `channels.manage` | yes | A | A | D | D | D |
| `wallAuditSettings` | `channels.manage` | yes | A | A | D | D | D |
| `wallAuditStart` | `channels.manage` | yes | A | A | D | D | D |
| `wallAuditStop` | `channels.manage` | yes | A | A | D | D | D |
| `vkConnectionGet` | `channels.view` | yes | A | A | A | A | A |
| `vkConnectionCheck` | `channels.manage` | yes | A | A | D | D | D |
| `vkConnectionResumePublications` | `channels.manage` | yes | A | A | D | D | D |

## Синхронизация

- `RbacOpenApiEndpointMapSyncTest` — падает, если в OpenAPI появился operationId без записи в карте.
- `RbacMatrixDocsSyncTest` — падает при рассинхроне product YAML и classpath-копии BE-6.
- `RbacMatrixFullCoverageTest` — все пары роль×action из YAML (unit).
- `RbacEndpointMatrixIT` / `RbacIdorMatrixIT` — HTTP; skip при 501.
- Сценарные TC-RBAC-01…05 / TC-IDOR-01 — `WorkspaceRbacIntegrationTest` (не дублируются).
