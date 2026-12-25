package ru.posts.grabber.text;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LinkDetectorTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "см. https://example.com/path",
                "зеркало https://vk.ru/club1",
                "коротко vk.com/wall-1_2",
                "зеркало http://news.example.org",
                "открой www.example.com",
                "коротко vk.cc/abc",
                "коротко clck.ru/3WeiDW",
                "канал t.me/durov",
                "сайт site.ru",
                "страница example.com/path",
                "портал «Путешествуем.РФ»",
                "портал Путешествуем.рф",
                "wiki [https://example.com/x|подробнее]",
                "wiki [vk.com/club1|сообщество]",
                "wiki [clck.ru/3WeiDW|ссылка]",
                "упоминание [id123|Иван Иванов]",
                "клуб [club123|Новости]",
                "паблик [public123|Страница]",
                "событие [event123|Встреча]",
                "волонтёры [club123|волонтёров культуры]"
            })
    void detectsSourceLinks(String text) {
        assertThat(LinkDetector.containsLink(text)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "просто текст без ссылок",
                "конец.Начало предложения",
                "слово.Слово",
                "см. рис. 2",
                "Node.js и ASP",
                "встреча в 12.30",
                "файл README без домена"
            })
    void ignoresNonLinks(String text) {
        assertThat(LinkDetector.containsLink(text)).isFalse();
    }

    @Test
    @DisplayName("strips original URLs and keeps wiki labels")
    void stripsLinksAndKeepsWikiLabels() {
        assertThat(LinkDetector.stripLinks("Смотрите clck.ru/3WeiDW и https://example.com/a"))
                .isEqualTo("Смотрите и");
        assertThat(LinkDetector.stripLinks("Портал «Путешествуем.РФ» открыт"))
                .doesNotContain("Путешествуем")
                .contains("Портал")
                .contains("открыт");
        assertThat(LinkDetector.stripLinks("Читать [https://example.com|далее] тут"))
                .isEqualTo("Читать далее тут");
        assertThat(LinkDetector.stripLinks("Автор [id1|Иван] написал")).isEqualTo("Автор Иван написал");
        assertThat(LinkDetector.stripLinks("Для [club123|волонтёров культуры] открыт набор"))
                .isEqualTo("Для волонтёров культуры открыт набор");
        assertThat(LinkDetector.stripLinks("Паблик [public9|Лента] и событие [event8|Слёт]"))
                .isEqualTo("Паблик Лента и событие Слёт");
        assertThat(LinkDetector.stripLinks("конец.Начало")).isEqualTo("конец.Начало");
    }

    @Test
    void caseInsensitiveCyrillicTld() {
        assertThat(LinkDetector.containsLink("ПУТЕШЕСТВУЕМ.РФ")).isTrue();
        assertThat(LinkDetector.containsLink("ClCk.Ru/AbC")).isTrue();
        assertThat(LinkDetector.containsLink("T.ME/channel")).isTrue();
    }
}
