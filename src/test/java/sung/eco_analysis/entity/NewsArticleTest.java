package sung.eco_analysis.entity;

import org.junit.jupiter.api.Test;
import sung.eco_analysis.dto.NaverNewsItem;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class NewsArticleTest {

    private NaverNewsItem news(String pubDate) {
        NaverNewsItem item = new NaverNewsItem();
        item.setTitle("<b>환율</b> 급등");
        item.setDescription("달러 강세 &quot;지속&quot;");
        item.setLink("https://n.example/a");
        item.setOriginallink("https://origin.example/a");
        item.setPubDate(pubDate);
        return item;
    }

    @Test
    void from_convertsPubDateToKstLocalDateTime() {
        // UTC 15:30 → KST 다음 날 00:30 (날짜 범위 조회가 KST 기준이어야 함)
        NewsArticle a = NewsArticle.from(news("Tue, 16 Jun 2026 15:30:00 +0000"));

        assertThat(a.getPublishedAt()).isEqualTo(LocalDateTime.of(2026, 6, 17, 0, 30));
        assertThat(a.getPubDate()).isEqualTo("Tue, 16 Jun 2026 15:30:00 +0000");
    }

    @Test
    void from_keepsKstOffsetAsIs() {
        NewsArticle a = NewsArticle.from(news("Tue, 16 Jun 2026 10:00:00 +0900"));

        assertThat(a.getPublishedAt()).isEqualTo(LocalDateTime.of(2026, 6, 16, 10, 0));
    }

    @Test
    void from_unparsablePubDate_fallsBackToCollectedAt() {
        LocalDateTime before = LocalDateTime.now();
        NewsArticle a = NewsArticle.from(news("not a date"));
        LocalDateTime after = LocalDateTime.now();

        assertThat(a.getPublishedAt()).isEqualTo(a.getCollectedAt());
        assertThat(a.getPublishedAt()).isBetween(before, after);
        assertThat(a.isClassified()).isFalse();
    }

    @Test
    void toItem_unclassified_restoresFieldsWithNullCategories() {
        NaverNewsItem original = news("Tue, 16 Jun 2026 10:00:00 +0900");

        NaverNewsItem restored = NewsArticle.from(original).toItem();

        assertThat(restored.getTitle()).isEqualTo(original.getTitle());
        assertThat(restored.getDescription()).isEqualTo(original.getDescription());
        assertThat(restored.getLink()).isEqualTo(original.getLink());
        assertThat(restored.getOriginallink()).isEqualTo(original.getOriginallink());
        assertThat(restored.getPubDate()).isEqualTo(original.getPubDate());
        // 미분류는 null이어야 분석 단계가 키워드 매칭으로 폴백한다
        assertThat(restored.getCategories()).isNull();
    }

    @Test
    void applyCategories_roundTripsInOrderWithoutDuplicates() {
        NewsArticle a = NewsArticle.from(news("Tue, 16 Jun 2026 10:00:00 +0900"));

        a.applyCategories(List.of("FED", "EXPORT", "FED"));

        assertThat(a.isClassified()).isTrue();
        assertThat(a.toItem().getCategories()).containsExactly("FED", "EXPORT");
    }

    @Test
    void applyCategories_emptyOrNull_marksClassifiedWithEmptySet() {
        NewsArticle empty = NewsArticle.from(news("Tue, 16 Jun 2026 10:00:00 +0900"));
        empty.applyCategories(List.of());
        NewsArticle nul = NewsArticle.from(news("Tue, 16 Jun 2026 10:00:00 +0900"));
        nul.applyCategories(null);

        // 분류했으나 해당 없음 → 빈 집합(null 아님)이라 키워드 폴백이 일어나지 않는다
        assertThat(empty.getCategories()).isEmpty();
        assertThat(empty.toItem().getCategories()).isNotNull().isEmpty();
        assertThat(nul.isClassified()).isTrue();
        assertThat(nul.toItem().getCategories()).isNotNull().isEmpty();
    }

    @Test
    void toItem_trimsAndSkipsBlankStoredCategories() {
        NewsArticle a = new NewsArticle();
        a.setClassified(true);
        a.setCategories(" FED || EXPORT ");

        assertThat(a.toItem().getCategories()).containsExactly("FED", "EXPORT");
    }
}
