package ru.posts.social.vk;

import com.fasterxml.jackson.databind.JsonNode;
import ru.posts.social.api.ErrorClass;
import ru.posts.social.api.SocialApiException;

/** Validates JSON returned by VK upload servers. Does not accept placeholder defaults. */
public final class VkUploadResponses {

    private VkUploadResponses() {}

    public static void requirePhotoUpload(JsonNode body) {
        requireObject(body, "photos.upload");
        rejectErrorField(body, "photos.upload");
        String photo = text(body, "photo");
        if (photo.isBlank() || "[]".equals(photo)) {
            invalid("photos.upload", "пустой photo");
        }
        long server = positiveNumber(body.get("server"));
        if (server <= 0) {
            invalid("photos.upload", "нет server");
        }
        if (text(body, "hash").isBlank()) {
            invalid("photos.upload", "нет hash");
        }
    }

    public static String photoField(JsonNode body) {
        requirePhotoUpload(body);
        return text(body, "photo");
    }

    public static String serverField(JsonNode body) {
        requirePhotoUpload(body);
        JsonNode server = body.get("server");
        return server.isNumber() ? server.asText() : text(body, "server");
    }

    public static String hashField(JsonNode body) {
        requirePhotoUpload(body);
        return text(body, "hash");
    }

    public static JsonNode requireSavedPhoto(JsonNode saveBody) {
        if (saveBody == null) {
            retryable("photos.saveWallPhoto", "пустой ответ");
        }
        JsonNode response = saveBody.path("response");
        JsonNode photo = response.isArray() && !response.isEmpty() ? response.get(0) : response;
        if (photo == null || photo.isMissingNode() || photo.isNull() || !photo.isObject()) {
            invalid("photos.saveWallPhoto", "пустой response");
        }
        if (photo.path("id").asLong(0) == 0 || photo.path("owner_id").asLong(0) == 0) {
            invalid("photos.saveWallPhoto", "нет id или owner_id");
        }
        return photo;
    }

    public static void requireVideoUpload(JsonNode uploadBody, JsonNode saveResponse) {
        requireObject(uploadBody, "video.upload");
        rejectErrorField(uploadBody, "video.upload");
        long videoId = firstPositive(uploadBody, "video_id", "vid");
        long ownerId = signedNonZero(uploadBody.get("owner_id"));
        if (videoId <= 0 || ownerId == 0) {
            invalid("video.upload", "нет video_id или owner_id");
        }
        if (saveResponse != null && saveResponse.isObject()) {
            long savedVideo = firstPositive(saveResponse, "video_id", "vid");
            long savedOwner = signedNonZero(saveResponse.get("owner_id"));
            if (savedVideo > 0 && savedVideo != videoId) {
                invalid("video.upload", "video_id не совпал с video.save");
            }
            if (savedOwner != 0 && savedOwner != ownerId) {
                invalid("video.upload", "owner_id не совпал с video.save");
            }
        }
    }

    public static String requireDocFile(JsonNode body) {
        requireObject(body, "docs.upload");
        rejectErrorField(body, "docs.upload");
        String file = text(body, "file");
        if (file.isBlank()) {
            invalid("docs.upload", "нет file");
        }
        return file;
    }

    public static long[] requireClipUpload(JsonNode uploadBody, JsonNode createResponse) {
        requireObject(uploadBody, "clips.upload");
        rejectErrorField(uploadBody, "clips.upload");
        long videoId = firstPositive(uploadBody, "video_id");
        if (videoId <= 0 && createResponse != null) {
            videoId = firstPositive(createResponse, "video_id");
        }
        long ownerId = signedNonZero(uploadBody.get("owner_id"));
        if (ownerId == 0 && createResponse != null) {
            ownerId = signedNonZero(createResponse.get("owner_id"));
        }
        if (videoId <= 0 || ownerId == 0) {
            invalid("clips.upload", "нет video_id или owner_id");
        }
        return new long[] {ownerId, videoId};
    }

    public static void requireStoryUpload(JsonNode body) {
        requireObject(body, "stories.upload");
        rejectErrorField(body, "stories.upload");
        if (body.isObject() && body.isEmpty()) {
            invalid("stories.upload", "пустой объект");
        }
    }

    private static void requireObject(JsonNode body, String method) {
        if (body == null || body.isNull() || body.isMissingNode()) {
            retryable(method, "пустой ответ сервера загрузки");
        }
        if (!body.isObject()) {
            invalid(method, "ответ не JSON-объект");
        }
    }

    private static void rejectErrorField(JsonNode body, String method) {
        JsonNode error = body.get("error");
        if (error == null || error.isNull()) {
            return;
        }
        String detail = error.isTextual() ? error.asText() : error.toString();
        if (detail.length() > 240) {
            detail = detail.substring(0, 240);
        }
        invalid(method, "сервер загрузки вернул error: " + VkFailureLog.redact(detail));
    }

    private static String text(JsonNode body, String field) {
        JsonNode node = body.get(field);
        if (node == null || node.isNull()) {
            return "";
        }
        return node.asText("").trim();
    }

    private static long positiveNumber(JsonNode node) {
        if (node == null || node.isNull()) {
            return 0;
        }
        if (node.isNumber()) {
            return node.asLong(0);
        }
        String raw = node.asText("").trim();
        if (raw.isEmpty()) {
            return 0;
        }
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    private static long signedNonZero(JsonNode node) {
        long value = positiveNumber(node);
        if (node != null && node.isNumber() && node.asLong(0) < 0) {
            return node.asLong(0);
        }
        if (node != null && node.isTextual()) {
            try {
                return Long.parseLong(node.asText("").trim());
            } catch (NumberFormatException ex) {
                return 0;
            }
        }
        return value;
    }

    private static long firstPositive(JsonNode body, String... fields) {
        if (body == null) {
            return 0;
        }
        for (String field : fields) {
            long value = positiveNumber(body.get(field));
            if (value > 0) {
                return value;
            }
        }
        return 0;
    }

    private static void invalid(String method, String reason) {
        throw failure(ErrorClass.PERMANENT, method, reason);
    }

    private static void retryable(String method, String reason) {
        throw failure(ErrorClass.RETRYABLE, method, reason);
    }

    private static SocialApiException failure(ErrorClass errorClass, String method, String reason) {
        return new SocialApiException(
                errorClass,
                "VK " + method + ": " + reason,
                null,
                null,
                null,
                null,
                method,
                null,
                errorClass == ErrorClass.RETRYABLE ? "retryable" : "vk_denied:" + method);
    }
}
