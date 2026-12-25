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
import ru.posts.api.contest.ContestService;
import ru.posts.api.web.dto.contest.ContestDtos;
import ru.posts.security.auth.SecurityAuthSupport;

@RestController
@Validated
@Profile("!openapi")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Contests", description = "VK interactive contests and giveaway winner picker")
@OpenApiResponses
public class ContestController {

    private final ContestService contestService;

    public ContestController(ContestService contestService) {
        this.contestService = contestService;
    }

    @GetMapping("/api/v1/contests/catalog")
    @Operation(operationId = "contestsCatalog", summary = "Contest catalog: current, core mechanics and themes")
    public ContestDtos.ContestCatalog catalog(@RequestParam UUID workspaceId) {
        return contestService.catalog(SecurityAuthSupport.requirePrincipal().userId(), workspaceId);
    }

    @GetMapping("/api/v1/contests")
    @Operation(operationId = "contestsList", summary = "List workspace contests")
    public ContestDtos.ContestList list(@RequestParam UUID workspaceId) {
        return contestService.list(SecurityAuthSupport.requirePrincipal().userId(), workspaceId);
    }

    @PostMapping("/api/v1/contests")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "contestsCreate", summary = "Create a contest")
    public ContestDtos.Contest create(@Valid @RequestBody ContestDtos.ContestCreate request) {
        return contestService.create(SecurityAuthSupport.requirePrincipal().userId(), request);
    }

    @PatchMapping("/api/v1/contests/{id}")
    @Operation(operationId = "contestsPatch", summary = "Update a contest")
    public ContestDtos.Contest patch(@PathVariable UUID id, @Valid @RequestBody ContestDtos.ContestPatch request) {
        return contestService.patch(SecurityAuthSupport.requirePrincipal().userId(), id, request);
    }

    @DeleteMapping("/api/v1/contests/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "contestsDelete", summary = "Delete a contest")
    public void delete(@PathVariable UUID id) {
        contestService.delete(SecurityAuthSupport.requirePrincipal().userId(), id);
    }

    @GetMapping("/api/v1/contests/{id}/attempts")
    @Operation(operationId = "contestsAttempts", summary = "List contest attempts")
    public ContestDtos.ContestAttemptList attempts(@PathVariable UUID id) {
        return contestService.attempts(SecurityAuthSupport.requirePrincipal().userId(), id);
    }

    @PostMapping("/api/v1/contests/pick-winner")
    @Operation(operationId = "contestsPickWinner", summary = "Pick giveaway winners from a VK post")
    public ContestDtos.ContestPickWinnerResponse pickWinner(
            @Valid @RequestBody ContestDtos.ContestPickWinnerRequest request) {
        return contestService.pickWinner(SecurityAuthSupport.requirePrincipal().userId(), request);
    }
}
