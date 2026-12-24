package ru.posts.grabber.text;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TextSignalsTest {

    @Test
    void phoneAndLinkEdgeCases() {
        assertThat(TextSignals.containsPhone("пиши в лс")).isFalse();
        assertThat(TextSignals.containsPhone("тел: 8 (900) 111-22-33")).isTrue();
        assertThat(TextSignals.containsLink("без ссылок")).isFalse();
        assertThat(TextSignals.containsLink("https://youla.ru/x")).isTrue();
        assertThat(TextSignals.containsLink("clck.ru/3WeiDW")).isTrue();
        assertThat(TextSignals.containsLink("«Путешествуем.РФ»")).isTrue();
        assertThat(TextSignals.containsLink("конец.Начало")).isFalse();
        assertThat(TextSignals.stripPhones("A +79991234567 B")).isEqualTo("A B");
        assertThat(TextSignals.stripLinks("A clck.ru/3WeiDW B")).isEqualTo("A B");
    }

    @Test
    void capsIgnoresShortAndEmoji() {
        assertThat(TextSignals.capsRatio("ОК 🙂", 5)).isZero();
        assertThat(TextSignals.capsRatio("АБВГДЕЖЗИЙ", 5)).isEqualTo(1.0);
    }

    @Test
    void mentionsIncludeVkWikiAndHashtagsStayBlank() {
        assertThat(TextSignals.stripMentions("Привет @admin и [id1|Иван], [club2|Клуб]"))
                .isEqualTo("Привет и ,");
        assertThat(TextSignals.isBlankText("#tag @user [id1|Иван]")).isTrue();
        assertThat(TextSignals.isBlankText("есть текст [id1|Иван]")).isFalse();
        assertThat(TextSignals.containsErid("Реклама. erid: 2VtzqwABC")).isTrue();
        assertThat(TextSignals.containsErid("обычный пост")).isFalse();
    }
}
