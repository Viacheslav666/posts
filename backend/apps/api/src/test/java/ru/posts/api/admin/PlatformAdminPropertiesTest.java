package ru.posts.api.admin;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PlatformAdminPropertiesTest {

    @Test
    void matchesConfiguredIdsAndIgnoresBlankEntries() {
        UUID adminId = UUID.fromString("019a0000-0002-7000-8000-000000000001");
        PlatformAdminProperties properties = new PlatformAdminProperties();
        properties.setAdminIds(List.of(" ", adminId + ", 019a0000-0002-7000-8000-000000000099"));

        assertThat(properties.contains(adminId)).isTrue();
        assertThat(properties.contains(UUID.fromString("019a0000-0002-7000-8000-000000000099")))
                .isTrue();
        assertThat(properties.contains(UUID.fromString("019a0000-0002-7000-8000-000000000002")))
                .isFalse();
    }
}
