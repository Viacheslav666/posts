package ru.posts.api.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ru.posts.api.autopub.AutopubService;
import ru.posts.api.web.dto.autopub.AutopubDtos;
import ru.posts.security.auth.SecurityAuthSupport;

@RestController
@Validated
@Profile("!openapi")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Autopub", description = "Scheduled VK autopublication modules and rules")
@OpenApiResponses
public class AutopubController {

    private final AutopubService autopubService;

    public AutopubController(AutopubService autopubService) {
        this.autopubService = autopubService;
    }

    @GetMapping("/api/v1/autopub/modules")
    @Operation(operationId = "autopubModulesList", summary = "List autopublication modules")
    public AutopubDtos.AutopubModuleList listModules() {
        SecurityAuthSupport.requirePrincipal();
        return autopubService.listModules();
    }

    @PostMapping("/api/v1/autopub/modules/{type}/preview")
    @Operation(operationId = "autopubModulesPreview", summary = "Preview a generated autopublication post")
    public AutopubDtos.AutopubPreviewResponse preview(
            @PathVariable String type, @RequestBody(required = false) AutopubDtos.AutopubPreviewRequest request) {
        return autopubService.preview(SecurityAuthSupport.requirePrincipal().userId(), type, request);
    }

    @GetMapping("/api/v1/autopub/rules")
    @Operation(operationId = "autopubRulesList", summary = "List connected autopublication rules")
    public AutopubDtos.AutopubRuleList listRules(
            @RequestParam UUID workspaceId,
            @RequestParam(required = false) String moduleType,
            @RequestParam(required = false) UUID channelId) {
        return autopubService.listRules(
                SecurityAuthSupport.requirePrincipal().userId(), workspaceId, moduleType, channelId);
    }

    @PostMapping("/api/v1/autopub/rules")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "autopubRulesCreate", summary = "Connect a module to one or more VK channels")
    public AutopubDtos.AutopubRuleList createRules(@Valid @RequestBody AutopubDtos.AutopubRuleCreate request) {
        return autopubService.createRules(SecurityAuthSupport.requirePrincipal().userId(), request);
    }

    @PatchMapping("/api/v1/autopub/rules/{id}")
    @Operation(operationId = "autopubRulesPatch", summary = "Update autopublication rule")
    public AutopubDtos.AutopubRule patchRule(
            @PathVariable UUID id, @Valid @RequestBody AutopubDtos.AutopubRulePatch request) {
        return autopubService.patchRule(SecurityAuthSupport.requirePrincipal().userId(), id, request);
    }

    @DeleteMapping("/api/v1/autopub/rules/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "autopubRulesDelete", summary = "Delete autopublication rule")
    public void deleteRule(@PathVariable UUID id) {
        autopubService.deleteRule(SecurityAuthSupport.requirePrincipal().userId(), id);
    }

    @PostMapping("/api/v1/autopub/rules/{id}/run")
    @Operation(operationId = "autopubRulesRun", summary = "Run autopublication rule now")
    public AutopubDtos.AutopubRunResponse runRule(@PathVariable UUID id) {
        return autopubService.runRule(SecurityAuthSupport.requirePrincipal().userId(), id);
    }
}
