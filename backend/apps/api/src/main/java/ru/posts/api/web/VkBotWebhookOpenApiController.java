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
import ru.posts.api.error.NotImplementedException;

@RestController
@Profile("openapi")
@RequestMapping(path = "/api/v1/webhooks/vk-bots")
@Tag(name = "VK community bots", description = "VK Callback API for community bots")
public class VkBotWebhookOpenApiController {

    @PostMapping(path = "/{channelId}", produces = MediaType.TEXT_PLAIN_VALUE)
    @Operation(operationId = "webhooksVkBots", summary = "VK Callback API endpoint for community bots")
    public ResponseEntity<String> callback(@PathVariable UUID channelId, @RequestBody JsonNode body) {
        throw new NotImplementedException("openapi");
    }
}
