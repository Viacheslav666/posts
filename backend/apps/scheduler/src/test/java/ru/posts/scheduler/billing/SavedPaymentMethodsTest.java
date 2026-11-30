package ru.posts.scheduler.billing;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SavedPaymentMethodsTest {

    @Test
    void blankOrMissingMethodIsNotChargeable() {
        assertThat(SavedPaymentMethods.present(null)).isFalse();
        assertThat(SavedPaymentMethods.present("")).isFalse();
        assertThat(SavedPaymentMethods.present("   ")).isFalse();
        assertThat(SavedPaymentMethods.present("pm-saved-1")).isTrue();
    }
}
