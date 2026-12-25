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
import ru.posts.api.web.dto.contest.ContestDtos;

@RestController
@Profile("openapi")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Contests", description = "VK interactive contests and giveaway winner picker")
@OpenApiResponses
public class ContestOpenApiController {

    @GetMapping("/api/v1/contests/catalog")
    @Operation(operationId = "contestsCatalog", summary = "Contest catalog: current, core mechanics and themes")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = ContestDtos.ContestCatalog.class)))
    public ContestDtos.ContestCatalog catalog(@RequestParam UUID workspaceId) {
        throw new NotImplementedException("openapi");
    }

    @GetMapping("/api/v1/contests")
    @Operation(operationId = "contestsList", summary = "List workspace contests")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = ContestDtos.ContestList.class)))
    public ContestDtos.ContestList list(@RequestParam UUID workspaceId) {
        throw new NotImplementedException("openapi");
    }

    @PostMapping("/api/v1/contests")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "contestsCreate", summary = "Create a contest")
    @ApiResponse(
            responseCode = "201",
            description = "Created",
            content = @Content(schema = @Schema(implementation = ContestDtos.Contest.class)))
    public ContestDtos.Contest create(@Valid @RequestBody ContestDtos.ContestCreate request) {
        throw new NotImplementedException("openapi");
    }

    @PatchMapping("/api/v1/contests/{id}")
    @Operation(operationId = "contestsPatch", summary = "Update a contest")
    public ContestDtos.Contest patch(@PathVariable UUID id, @Valid @RequestBody ContestDtos.ContestPatch request) {
        throw new NotImplementedException("openapi");
    }

    @DeleteMapping("/api/v1/contests/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "contestsDelete", summary = "Delete a contest")
    public void delete(@PathVariable UUID id) {
        throw new NotImplementedException("openapi");
    }

    @GetMapping("/api/v1/contests/{id}/attempts")
    @Operation(operationId = "contestsAttempts", summary = "List contest attempts")
    public ContestDtos.ContestAttemptList attempts(@PathVariable UUID id) {
        throw new NotImplementedException("openapi");
    }

    @PostMapping("/api/v1/contests/pick-winner")
    @Operation(operationId = "contestsPickWinner", summary = "Pick giveaway winners from a VK post")
    public ContestDtos.ContestPickWinnerResponse pickWinner(
            @Valid @RequestBody ContestDtos.ContestPickWinnerRequest request) {
        throw new NotImplementedException("openapi");
    }
}
