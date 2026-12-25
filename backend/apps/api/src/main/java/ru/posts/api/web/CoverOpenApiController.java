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
import org.springframework.http.ResponseEntity;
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
import ru.posts.api.web.dto.cover.CoverDtos;

@RestController
@Profile("openapi")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Covers", description = "VK community cover builder (1920x768)")
@OpenApiResponses
public class CoverOpenApiController {

    @GetMapping("/api/v1/covers")
    @Operation(operationId = "coversList", summary = "List cover configs in a workspace")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = CoverDtos.CoverConfigList.class)))
    public CoverDtos.CoverConfigList list(@RequestParam UUID workspaceId) {
        throw new NotImplementedException("openapi");
    }

    @PostMapping("/api/v1/covers")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "coversCreate", summary = "Create a cover config")
    @ApiResponse(
            responseCode = "201",
            description = "Created",
            content = @Content(schema = @Schema(implementation = CoverDtos.CoverConfig.class)))
    public CoverDtos.CoverConfig create(@Valid @RequestBody CoverDtos.CoverConfigCreate request) {
        throw new NotImplementedException("openapi");
    }

    @GetMapping("/api/v1/covers/templates")
    @Operation(operationId = "coversTemplates", summary = "List built-in cover templates")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = CoverDtos.CoverTemplateList.class)))
    public CoverDtos.CoverTemplateList templates(@RequestParam UUID workspaceId) {
        throw new NotImplementedException("openapi");
    }

    @PatchMapping("/api/v1/covers/{id}")
    @Operation(operationId = "coversPatch", summary = "Update a cover config")
    public CoverDtos.CoverConfig patch(@PathVariable UUID id, @Valid @RequestBody CoverDtos.CoverConfigPatch request) {
        throw new NotImplementedException("openapi");
    }

    @DeleteMapping("/api/v1/covers/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "coversDelete", summary = "Delete a cover config")
    public void delete(@PathVariable UUID id) {
        throw new NotImplementedException("openapi");
    }

    @PostMapping(path = "/api/v1/covers/{id}/preview", produces = MediaType.IMAGE_PNG_VALUE)
    @Operation(operationId = "coversPreview", summary = "Render a live 1920x768 PNG preview")
    @ApiResponse(responseCode = "200", description = "PNG image", content = @Content(mediaType = "image/png"))
    public ResponseEntity<byte[]> preview(@PathVariable UUID id) {
        throw new NotImplementedException("openapi");
    }

    @PostMapping("/api/v1/covers/{id}/publish")
    @Operation(operationId = "coversPublish", summary = "Render and upload the cover to VK now")
    public CoverDtos.CoverPublishResult publish(@PathVariable UUID id) {
        throw new NotImplementedException("openapi");
    }
}
