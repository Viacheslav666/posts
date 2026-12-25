package ru.posts.grabber.ai;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import ru.posts.grabber.config.GrabberConfigSupport;
import ru.posts.grabber.config.GrabberProperties;
import ru.posts.grabber.notify.GrabberSettingReporter;
import ru.posts.persistence.entity.AutomationRuleEntity;
import ru.posts.persistence.entity.GrabberItemEntity;
import ru.posts.persistence.jdbc.WalletLedgerJdbc;

/**
 * Rewrites grabber text before transform. A failed rewrite, an unknown model, a disabled provider
 * or an empty balance keeps the original text and records one notification.
 */
@Service
@Profile("!openapi")
public class GrabberAiRewriteService {

    private static final Logger log = LoggerFactory.getLogger(GrabberAiRewriteService.class);

    private final GrabberProperties properties;
    private final ObjectProvider<GrabberRewriteProvider> providers;
    private final WalletLedgerJdbc ledger;
    private final GrabberSettingReporter settingReporter;

    public GrabberAiRewriteService(
            GrabberProperties properties,
            ObjectProvider<GrabberRewriteProvider> providers,
            WalletLedgerJdbc ledger,
            GrabberSettingReporter settingReporter) {
        this.properties = properties;
        this.providers = providers;
        this.ledger = ledger;
        this.settingReporter = settingReporter;
    }

    public record Attempt(boolean applied, String text, long costKopecks, String model) {
        public static Attempt unchanged(String text) {
            return new Attempt(false, text == null ? "" : text, 0L, "");
        }
    }

    public Attempt prepare(AutomationRuleEntity rule, GrabberItemEntity item, String sourceText, UUID userId) {
        String original = sourceText == null ? "" : sourceText;
        if (rule == null || !GrabberConfigSupport.aiRewriteEnabled(rule.getConfig())) {
            return Attempt.unchanged(original);
        }
        GrabberRewriteProvider provider = providers.getIfAvailable();
        if (!properties.getAi().isEnabled() || provider == null || !provider.enabled()) {
            notify(rule, userId, "disabled", "Нейросеть выключена. Пост опубликован без переписывания.");
            return Attempt.unchanged(original);
        }
        String model = GrabberConfigSupport.aiModel(rule.getConfig());
        if (!provider.models().contains(model)) {
            notify(
                    rule,
                    userId,
                    "unknown_model",
                    "Модель «" + model + "» недоступна. Пост опубликован без переписывания.");
            return Attempt.unchanged(original);
        }
        try {
            GrabberRewriteProvider.RewriteResult result =
                    provider.rewrite(new GrabberRewriteProvider.RewriteRequest(original, model, 0L));
            return appliedAttempt(original, model, result);
        } catch (RuntimeException ex) {
            log.warn(
                    "grabber AI rewrite failed rule={} item={}: {}",
                    rule.getId(),
                    item == null ? null : item.getId(),
                    ex.toString());
            notify(rule, userId, "provider_error", "Нейросеть не ответила. Пост опубликован без переписывания.");
            return Attempt.unchanged(original);
        }
    }

    /**
     * Editor rewrite: no grabber rule, no wallet charge. Returns {@code applied=false} when the
     * provider is missing, disabled, or fails so the API can answer with a user-facing error.
     */
    public Attempt rewritePlain(String sourceText, String model, String tone) {
        String original = sourceText == null ? "" : sourceText;
        GrabberRewriteProvider provider = providers.getIfAvailable();
        if (!properties.getAi().isEnabled() || provider == null || !provider.enabled()) {
            return Attempt.unchanged(original);
        }
        String resolvedModel = model == null || model.isBlank()
                ? provider.models().stream().findFirst().orElse("stub")
                : model.trim();
        if (!provider.models().contains(resolvedModel)) {
            return Attempt.unchanged(original);
        }
        try {
            GrabberRewriteProvider.RewriteResult result =
                    provider.rewrite(new GrabberRewriteProvider.RewriteRequest(original, resolvedModel, 0L, tone));
            return appliedAttempt(original, resolvedModel, result);
        } catch (RuntimeException ex) {
            log.warn("editor AI rewrite failed: {}", ex.toString());
            return Attempt.unchanged(original);
        }
    }

    private Attempt appliedAttempt(String original, String model, GrabberRewriteProvider.RewriteResult result) {
        String rewritten = result.text() == null ? original : result.text();
        long cost = Math.max(0L, properties.getAi().getCostKopecks());
        String chargedModel = result.model() == null || result.model().isBlank() ? model : result.model();
        return new Attempt(true, rewritten, cost, chargedModel);
    }

    /** Charges the wallet. Returns false when the balance is too low — caller keeps the original text. */
    public boolean charge(AutomationRuleEntity rule, GrabberItemEntity item, Attempt attempt, UUID userId) {
        if (attempt == null || !attempt.applied() || attempt.costKopecks() <= 0 || item == null || rule == null) {
            return true;
        }
        WalletLedgerJdbc.DebitOutcome outcome = ledger.tryDebit(
                rule.getWorkspaceId(),
                attempt.costKopecks(),
                "neural",
                "neural:grabber:" + item.getId(),
                item.getId(),
                "Нейросеть: " + attempt.model());
        if (outcome != null && outcome.charged()) {
            return true;
        }
        log.warn(
                "grabber AI insufficient funds workspace={} item={} need={}",
                rule.getWorkspaceId(),
                item.getId(),
                attempt.costKopecks());
        notify(
                rule,
                userId,
                "insufficient_funds",
                "Недостаточно средств для нейросети. Пост опубликован без переписывания.");
        return false;
    }

    private void notify(AutomationRuleEntity rule, UUID userId, String code, String message) {
        UUID actor = userId != null ? userId : rule.getCreatedBy();
        settingReporter.reportUserNotice(actor, rule, "ai_rewrite", code, message);
    }
}
