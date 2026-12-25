package ru.posts.api.web;

import io.swagger.v3.oas.annotations.Operation;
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
import ru.posts.api.web.dto.bots.VkBotDtos;

@RestController
@Profile("openapi")
@RequestMapping(path = "/api/v1/bots", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "VK community bots", description = "VK community bot types and configs")
@OpenApiResponses
public class VkBotOpenApiController {

    @GetMapping("/types")
    @Operation(operationId = "botsTypesList", summary = "List VK community bot types")
    public VkBotDtos.VkBotTypeList types() {
        throw new NotImplementedException("openapi");
    }

    @GetMapping("/configs")
    @Operation(operationId = "botsConfigsList", summary = "List configured community bots")
    public VkBotDtos.VkBotConfigList list(@RequestParam UUID workspaceId) {
        throw new NotImplementedException("openapi");
    }

    @PostMapping("/configs")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "botsConfigsCreate", summary = "Connect a community bot")
    public VkBotDtos.VkBotConfig create(@Valid @RequestBody VkBotDtos.VkBotConfigCreate request) {
        throw new NotImplementedException("openapi");
    }

    @PatchMapping("/configs/{id}")
    @Operation(operationId = "botsConfigsPatch", summary = "Update community bot settings")
    public VkBotDtos.VkBotConfig patch(@PathVariable UUID id, @Valid @RequestBody VkBotDtos.VkBotConfigPatch request) {
        throw new NotImplementedException("openapi");
    }

    @DeleteMapping("/configs/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "botsConfigsDelete", summary = "Delete community bot config")
    public void delete(@PathVariable UUID id) {
        throw new NotImplementedException("openapi");
    }

    @GetMapping("/configs/{id}/logs")
    @Operation(operationId = "botsConfigsLogs", summary = "Recent bot events and errors")
    public VkBotDtos.VkBotEventLogList logs(@PathVariable UUID id) {
        throw new NotImplementedException("openapi");
    }
}
