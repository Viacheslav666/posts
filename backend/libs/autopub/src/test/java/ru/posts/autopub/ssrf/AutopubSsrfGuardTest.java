package ru.posts.autopub.ssrf;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class AutopubSsrfGuardTest {

    @Test
    void blocksLoopbackAndPrivateHosts() {
        assertThatThrownBy(() -> AutopubSsrfGuard.validateHttpUrl("http://127.0.0.1/feed.xml"))
                .isInstanceOf(AutopubSsrfException.class);
        assertThatThrownBy(() -> AutopubSsrfGuard.validateHttpUrl("http://localhost/feed"))
                .isInstanceOf(AutopubSsrfException.class);
        assertThatThrownBy(() -> AutopubSsrfGuard.validateHttpUrl("http://192.168.0.10/json"))
                .isInstanceOf(AutopubSsrfException.class);
        assertThatThrownBy(() -> AutopubSsrfGuard.validateHttpUrl("http://10.0.0.5/rss"))
                .isInstanceOf(AutopubSsrfException.class);
        assertThatThrownBy(() -> AutopubSsrfGuard.validateHttpUrl("file:///etc/passwd"))
                .isInstanceOf(AutopubSsrfException.class);
    }

    @Test
    void allowsPublicHttpsLiteralWhenNotPrivate() {
        AutopubSsrfGuard.validateHttpUrl("https://1.1.1.1/feed.xml");
    }
}
