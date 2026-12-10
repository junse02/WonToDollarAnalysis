package sung.eco_analysis.dto;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class NaverNewsItemTest {

    private NaverNewsItem item(String title, String description) {
        NaverNewsItem item = new NaverNewsItem();
        item.setTitle(title);
        item.setDescription(description);
        return item;
    }

    @Test
    void cleanTitle_removesBoldTagsAndDecodesQuotAndAmp() {
        NaverNewsItem item = item("<b>환율</b> &quot;급등&quot; S&amp;P", null);

        assertThat(item.getCleanTitle()).isEqualTo("환율 \"급등\" S&P");
    }

    @Test
    void cleanTitle_decodesAposAndNumericEntities() {
        NaverNewsItem item = item("&apos;강달러&apos; 지속&#39;", null);

        assertThat(item.getCleanTitle()).isEqualTo("'강달러' 지속'");
    }

    @Test
    void cleanText_decodesEscapedAngleBracketsWithoutTreatingThemAsTags() {
        // 원문 글자 "<b>"는 엔티티로 내려온다 → 태그 제거 후 복원되어 글자로 남아야 한다
        NaverNewsItem item = item("<b>원화</b> &lt;b&gt;약세&lt;/b&gt;", "1,400원 &gt; 1,350원");

        assertThat(item.getCleanTitle()).isEqualTo("원화 <b>약세</b>");
        assertThat(item.getCleanDescription()).isEqualTo("1,400원 > 1,350원");
    }

    @Test
    void cleanText_doubleEscapedAmpDecodesOnlyOnce() {
        NaverNewsItem item = item("AT&amp;amp;T &amp;apos;", null);

        assertThat(item.getCleanTitle()).isEqualTo("AT&amp;T &apos;");
    }

    @Test
    void cleanText_nullBecomesEmpty() {
        NaverNewsItem item = item(null, null);

        assertThat(item.getCleanTitle()).isEmpty();
        assertThat(item.getCleanDescription()).isEmpty();
    }
}
