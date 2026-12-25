package ru.posts.common.admin;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ServiceAdminIdsTest {

    @Test
    void parsesCommaSeparatedUuidAndNumericIds() {
        var ids = ServiceAdminIds.parse(" 019a0000-0002-7000-8000-000000000001, 42, vk-9 ");
        UUID userId = UUID.fromString("019a0000-0002-7000-8000-000000000001");
        assertThat(ServiceAdminIds.matches(ids, userId, 7L, List.of())).isTrue();
        assertThat(ServiceAdminIds.matches(ids, UUID.randomUUID(), 42L, List.of()))
                .isTrue();
        assertThat(ServiceAdminIds.matches(ids, UUID.randomUUID(), 1L, List.of("VK-9")))
                .isTrue();
        assertThat(ServiceAdminIds.matches(ids, UUID.randomUUID(), 1L, List.of("other")))
                .isFalse();
    }

    @Test
    void emptyConfigMatchesNobody() {
        assertThat(ServiceAdminIds.parse("  ")).isEmpty();
        assertThat(ServiceAdminIds.matches(ServiceAdminIds.parse(null), UUID.randomUUID(), 1L, List.of("1")))
                .isFalse();
    }
}
