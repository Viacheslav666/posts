package ru.posts.social.vk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import ru.posts.social.api.ErrorClass;
import ru.posts.social.api.SocialApiException;

class VkUploadResponsesTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void rejectsPlaceholderAndNonStringPhotos() throws Exception {
        for (String value : java.util.List.of("[]", "false", "0", "null", "\"[  ]\"", "\"null\"")) {
            var body = mapper.readTree("{\"server\":1,\"hash\":\"h\",\"photo\":" + value + "}");
            assertThatThrownBy(() -> VkUploadResponses.requirePhotoUpload(body)).isInstanceOf(SocialApiException.class);
        }
    }

    @Test
    void acceptsRealPhotoUpload() throws Exception {
        var body = mapper.readTree("{\"server\":1,\"photo\":\"[x]\",\"hash\":\"h\"}");
        VkUploadResponses.requirePhotoUpload(body);
        assertThat(VkUploadResponses.serverField(body)).isEqualTo("1");
        assertThat(VkUploadResponses.hashField(body)).isEqualTo("h");
    }

    @Test
    void rejectsMissingServerAndEmptyPhoto() throws Exception {
        var missingServer = mapper.readTree("{\"photo\":\"[x]\",\"hash\":\"h\"}");
        assertThatThrownBy(() -> VkUploadResponses.requirePhotoUpload(missingServer))
                .isInstanceOf(SocialApiException.class)
                .extracting(ex -> ((SocialApiException) ex).errorClass())
                .isEqualTo(ErrorClass.PERMANENT);

        var emptyPhoto = mapper.readTree("{\"server\":1,\"photo\":\"[]\",\"hash\":\"h\"}");
        assertThatThrownBy(() -> VkUploadResponses.requirePhotoUpload(emptyPhoto))
                .isInstanceOf(SocialApiException.class);
    }

    @Test
    void rejectsSavedPhotoWithoutIds() throws Exception {
        var body = mapper.readTree("{\"response\":[{\"id\":0,\"owner_id\":0}]}");
        assertThatThrownBy(() -> VkUploadResponses.requireSavedPhoto(body))
                .isInstanceOf(SocialApiException.class)
                .matches(ex -> "photos.saveWallPhoto"
                        .equals(((SocialApiException) ex).method().orElse(null)));
    }

    @Test
    void videoMustCarryIds() throws Exception {
        var upload = mapper.readTree("{\"video_id\":4,\"owner_id\":-9}");
        var save = mapper.readTree("{\"video_id\":4,\"owner_id\":-9}");
        VkUploadResponses.requireVideoUpload(upload, save);

        var mismatch = mapper.readTree("{\"video_id\":5,\"owner_id\":-9}");
        assertThatThrownBy(() -> VkUploadResponses.requireVideoUpload(upload, mismatch))
                .isInstanceOf(SocialApiException.class);
    }

    @Test
    void docAndStoryRejectEmpty() throws Exception {
        assertThat(VkUploadResponses.requireDocFile(mapper.readTree("{\"file\":\"abc\"}")))
                .isEqualTo("abc");
        assertThatThrownBy(() -> VkUploadResponses.requireDocFile(mapper.readTree("{\"file\":\"\"}")))
                .isInstanceOf(SocialApiException.class);
        assertThatThrownBy(() -> VkUploadResponses.requireStoryUpload(mapper.readTree("{}")))
                .isInstanceOf(SocialApiException.class);
        VkUploadResponses.requireStoryUpload(mapper.readTree("{\"server\":1,\"photo\":\"x\",\"hash\":\"h\"}"));
    }
}
