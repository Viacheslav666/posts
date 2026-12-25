package ru.posts.api.web;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ru.posts.api.contest.ContestWebhookService;

@RestController
@Profile("!openapi")
@RequestMapping(path = "/api/v1/webhooks")
@Tag(name = "Contest webhooks", description = "VK Callback API for interactive contests")
public class ContestWebhookController {

    private final ContestWebhookService webhookService;

    public ContestWebhookController(ContestWebhookService webhookService) {
        this.webhookService = webhookService;
    }

    @PostMapping(path = "/vk-contests/{channelId}", produces = MediaType.TEXT_PLAIN_VALUE)
    @Operation(operationId = "webhooksVkContests", summary = "VK Callback API endpoint for contests")
    public ResponseEntity<String> vkContests(@PathVariable UUID channelId, @RequestBody JsonNode body) {
        String type = body.path("type").asText("");
        if ("confirmation".equals(type)) {
            return ResponseEntity.ok()
                    .contentType(MediaType.TEXT_PLAIN)
                    .body(webhookService.confirmationCode(channelId));
        }
        webhookService.assertSecret(channelId, body);
        webhookService.handleWallReply(channelId, body);
        return ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).body("ok");
    }
}
