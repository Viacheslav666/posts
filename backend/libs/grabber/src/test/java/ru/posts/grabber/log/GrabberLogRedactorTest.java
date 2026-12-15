package ru.posts.grabber.log;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class GrabberLogRedactorTest {

    @Test
    void stripsAssignedSecretsAndJsonFields() {
        String raw = "access_token=vk1.secret refresh_token:another \"kek\":\"wrapped-key\" password=hunter2";

        String redacted = GrabberLogRedactor.redact(raw);

        assertThat(redacted).doesNotContain("vk1.secret", "another", "wrapped-key", "hunter2");
        assertThat(redacted).contains("access_token=[redacted]", "refresh_token:[redacted]", "\"kek\":\"[redacted]\"");
    }
}
