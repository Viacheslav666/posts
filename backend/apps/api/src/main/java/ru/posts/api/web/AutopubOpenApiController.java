package ru.posts.api.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
import ru.posts.api.error.NotImplementedException;
import ru.posts.api.web.dto.autopub.AutopubDtos;

@RestController
@Profile("openapi")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Autopub", description = "Scheduled VK autopublication modules and rules")
@OpenApiResponses
public class AutopubOpenApiController {

    @GetMapping("/api/v1/autopub/modules")
    @Operation(operationId = "autopubModulesList", summary = "List autopublication modules")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = AutopubDtos.AutopubModuleList.class)))
    public AutopubDtos.AutopubModuleList listModules() {
        throw new NotImplementedException("openapi");
    }

    @PostMapping("/api/v1/autopub/modules/{type}/preview")
    @Operation(operationId = "autopubModulesPreview", summary = "Preview a generated autopublication post")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = AutopubDtos.AutopubPreviewResponse.class)))
    public AutopubDtos.AutopubPreviewResponse preview(
            @PathVariable String type, @RequestBody(required = false) AutopubDtos.AutopubPreviewRequest request) {
        throw new NotImplementedException("openapi");
    }

    @GetMapping("/api/v1/autopub/rules")
    @Operation(operationId = "autopubRulesList", summary = "List connected autopublication rules")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = AutopubDtos.AutopubRuleList.class)))
    public AutopubDtos.AutopubRuleList listRules(
            @RequestParam UUID workspaceId,
            @RequestParam(required = false) String moduleType,
            @RequestParam(required = false) UUID channelId) {
        throw new NotImplementedException("openapi");
    }

    @PostMapping("/api/v1/autopub/rules")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "autopubRulesCreate", summary = "Connect a module to one or more VK channels")
    @ApiResponse(
            responseCode = "201",
            description = "Created",
            content = @Content(schema = @Schema(implementation = AutopubDtos.AutopubRuleList.class)))
    public AutopubDtos.AutopubRuleList createRules(@Valid @RequestBody AutopubDtos.AutopubRuleCreate request) {
        throw new NotImplementedException("openapi");
    }

    @PatchMapping("/api/v1/autopub/rules/{id}")
    @Operation(operationId = "autopubRulesPatch", summary = "Update autopublication rule")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = AutopubDtos.AutopubRule.class)))
    public AutopubDtos.AutopubRule patchRule(
            @PathVariable UUID id, @Valid @RequestBody AutopubDtos.AutopubRulePatch request) {
        throw new NotImplementedException("openapi");
    }

    @DeleteMapping("/api/v1/autopub/rules/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "autopubRulesDelete", summary = "Delete autopublication rule")
    public void deleteRule(@PathVariable UUID id) {
        throw new NotImplementedException("openapi");
    }

    @PostMapping("/api/v1/autopub/rules/{id}/run")
    @Operation(operationId = "autopubRulesRun", summary = "Run autopublication rule now")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = AutopubDtos.AutopubRunResponse.class)))
    public AutopubDtos.AutopubRunResponse runRule(@PathVariable UUID id) {
        throw new NotImplementedException("openapi");
    }
}
