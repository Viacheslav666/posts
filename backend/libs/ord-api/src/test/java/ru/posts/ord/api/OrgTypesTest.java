package ru.posts.ord.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class OrgTypesTest {

    @Test
    void mapsSelfEmployedToPhysicalForVkOrd() {
        assertThat(OrgTypes.toVkOrd("self_employed")).isEqualTo("physical");
        assertThat(OrgTypes.toYandexOrd("self_employed")).isEqualTo("fl");
        assertThat(OrgTypes.isPhysicalLike("self_employed")).isTrue();
        assertThat(OrgTypes.isSupported("self_employed")).isTrue();
    }
}
