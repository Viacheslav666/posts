package ru.posts.cover.ssrf;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class CoverSsrfGuardTest {

    @Test
    void blocksLoopbackPrivateAndMetadata() {
        assertThatThrownBy(() -> CoverSsrfGuard.validateHttpUrl("http://127.0.0.1/feed.xml"))
                .isInstanceOf(CoverSsrfBlockedException.class);
        assertThatThrownBy(() -> CoverSsrfGuard.validateHttpUrl("http://localhost/feed"))
                .isInstanceOf(CoverSsrfBlockedException.class);
        assertThatThrownBy(() -> CoverSsrfGuard.validateHttpUrl("http://169.254.169.254/latest/meta-data"))
                .isInstanceOf(CoverSsrfBlockedException.class);
        assertThatThrownBy(() -> CoverSsrfGuard.validateHttpUrl("http://10.0.0.5/x"))
                .isInstanceOf(CoverSsrfBlockedException.class);
        assertThatThrownBy(() -> CoverSsrfGuard.validateHttpUrl("http://192.168.1.1/x"))
                .isInstanceOf(CoverSsrfBlockedException.class);
        assertThatThrownBy(() -> CoverSsrfGuard.validateHttpUrl("file:///etc/passwd"))
                .isInstanceOf(CoverSsrfBlockedException.class);
        assertThatThrownBy(() -> CoverSsrfGuard.validateHttpUrl("ftp://example.com/feed"))
                .isInstanceOf(CoverSsrfBlockedException.class);
    }
}
