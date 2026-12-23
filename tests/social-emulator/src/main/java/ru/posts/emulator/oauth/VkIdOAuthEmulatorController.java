package ru.posts.emulator.oauth;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * VK ID (id.vk.ru) and publisher {@code /oauth2/auth} stubs for compose profile {@code full}.
 *
 * <p>Mirrors VK ID OAuth 2.1: the {@code authorization_code} grant requires {@code code}, {@code code_verifier},
 * {@code client_id} and {@code device_id}; {@code /oauth2/user_info} wraps the profile in {@code user}.
 * Refresh tokens issued here are single-use. Query parameters and form fields are both accepted so
 * {@code SDK_COMPATIBLE} refresh can be imitated.
 */
@RestController
public class VkIdOAuthEmulatorController {

    private static final List<String> AUTH_CODE_REQUIRED = List.of("code", "code_verifier", "client_id", "device_id");
    private static final String DEFAULT_SCOPE = "groups wall photos video docs";
    private static final int DEFAULT_PERMISSION_MASK = 4 | 16 | 8192 | 131072 | 262144;

    private final Set<String> liveRefreshTokens = ConcurrentHashMap.newKeySet();
    private final Set<String> spentRefreshTokens = ConcurrentHashMap.newKeySet();

    @GetMapping("/authorize")
    public Map<String, Object> authorize(@RequestParam MultiValueMap<String, String> params) {
        return Map.of("ok", true, "provider", "vk-id", "params", params.toSingleValueMap());
    }

    @PostMapping(
            path = "/oauth2/auth",
            consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> token(@RequestParam MultiValueMap<String, String> form) {
        String grant = form.getFirst("grant_type");
        if ("authorization_code".equals(grant)) {
            for (String param : AUTH_CODE_REQUIRED) {
                String value = form.getFirst(param);
                if (value == null || value.isBlank()) {
                    return ResponseEntity.badRequest()
                            .body(Map.of("error", "invalid_request", "error_description", param + " is missing"));
                }
            }
        }
        if ("refresh_token".equals(grant)) {
            String refresh = form.getFirst("refresh_token");
            if (refresh == null || refresh.isBlank()) {
                return ResponseEntity.badRequest()
                        .body(Map.of("error", "invalid_request", "error_description", "refresh_token is missing"));
            }
            if (refresh.startsWith("emu-rt-")) {
                if (spentRefreshTokens.contains(refresh) || !liveRefreshTokens.contains(refresh)) {
                    return ResponseEntity.badRequest().body(Map.of("error", "invalid_grant"));
                }
                liveRefreshTokens.remove(refresh);
                spentRefreshTokens.add(refresh);
            }
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("access_token", "emulator-vk-id-access-token");
        body.put("token_type", "bearer");
        body.put("expires_in", 3600);
        body.put("user_id", "10001");
        body.put("email", "vk-id@emulator.local");
        body.put("scope", scopeOf(form));
        if ("refresh_token".equals(grant) || "authorization_code".equals(grant)) {
            String issued = "emu-rt-" + UUID.randomUUID();
            liveRefreshTokens.add(issued);
            body.put("refresh_token", issued);
        }
        String state = form.getFirst("state");
        if (state != null) {
            body.put("state", state);
        }
        return ResponseEntity.ok(body);
    }

    @RequestMapping(
            value = "/oauth2/user_info",
            method = {RequestMethod.GET, RequestMethod.POST},
            produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> userInfo() {
        return Map.of(
                "user",
                Map.of(
                        "user_id", "10001",
                        "email", "vk-id@emulator.local",
                        "first_name", "Emulator",
                        "last_name", "VkId"));
    }

    @RequestMapping(
            value = "/method/account.getAppPermissions",
            method = {RequestMethod.GET, RequestMethod.POST},
            produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> appPermissions() {
        return Map.of("response", DEFAULT_PERMISSION_MASK);
    }

    private static String scopeOf(MultiValueMap<String, String> form) {
        String requested = form.getFirst("scope");
        if (requested != null && !requested.isBlank()) {
            return requested.trim();
        }
        return DEFAULT_SCOPE;
    }
}
