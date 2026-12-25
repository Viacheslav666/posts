package ru.posts.api.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.posts.api.account.AccountService;
import ru.posts.api.web.dto.account.AccountDtos;
import ru.posts.security.auth.SecurityAuthSupport;

@RestController
@Validated
@RequestMapping(path = "/api/v1/account", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Account", description = "Personal cabinet: overview, partnership, activity, paid access")
@OpenApiResponses
public class AccountController {

    private final AccountService accountService;

    public AccountController(AccountService accountService) {
        this.accountService = accountService;
    }

    @GetMapping
    @Operation(operationId = "accountGet", summary = "Personal cabinet overview")
    @ApiResponse(
            responseCode = "200",
            content = @Content(schema = @Schema(implementation = AccountDtos.Overview.class)))
    public AccountDtos.Overview overview(@RequestParam UUID workspaceId) {
        return accountService.overview(SecurityAuthSupport.requirePrincipal().userId(), workspaceId);
    }

    @GetMapping("/partnership")
    @Operation(operationId = "accountPartnership", summary = "Referral link and invited users")
    @ApiResponse(
            responseCode = "200",
            content = @Content(schema = @Schema(implementation = AccountDtos.Partnership.class)))
    public AccountDtos.Partnership partnership() {
        return accountService.partnership(SecurityAuthSupport.requirePrincipal().userId());
    }

    @GetMapping("/activity")
    @Operation(operationId = "accountActivity", summary = "Personal cabinet activity log")
    @ApiResponse(
            responseCode = "200",
            content = @Content(schema = @Schema(implementation = AccountDtos.ActivityPage.class)))
    public AccountDtos.ActivityPage activity(
            @RequestParam(required = false) UUID workspaceId,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit) {
        return accountService.activity(SecurityAuthSupport.requirePrincipal().userId(), workspaceId, cursor, limit);
    }

    @PostMapping("/paid-access")
    @Operation(operationId = "accountPaidAccess", summary = "Enable or disable paid access for a workspace")
    @ApiResponse(
            responseCode = "200",
            content = @Content(schema = @Schema(implementation = AccountDtos.Subscription.class)))
    public AccountDtos.Subscription paidAccess(@Valid @RequestBody AccountDtos.PaidAccessRequest request) {
        return accountService.setPaidAccess(
                SecurityAuthSupport.requirePrincipal().userId(), request);
    }
}
