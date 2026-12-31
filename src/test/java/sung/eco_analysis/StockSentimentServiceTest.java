package sung.eco_analysis;

import org.junit.jupiter.api.Test;
import sung.eco_analysis.dto.NaverNewsItem;
import sung.eco_analysis.service.StockSentimentService;
import sung.eco_analysis.service.StockSentimentService.ItemSentiment;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class StockSentimentServiceTest {

    private final StockSentimentService service = new StockSentimentService();

    private NaverNewsItem news(String title) {
        NaverNewsItem item = new NaverNewsItem();
        item.setTitle(title);
        item.setDescription("");
        return item;
    }

    @Test
    void positiveNews_dominant_isBullish() {
        var result = service.analyze(List.of(
                news("삼성전자 신고가 경신"),
                news("호실적에 급등"),
                news("목표가 상향")
        ));
        assertThat(result.label()).isEqualTo("호재 우세");
        assertThat(result.score()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void negativeNews_dominant_isBearish() {
        var result = service.analyze(List.of(
                news("실적 부진에 급락"),
                news("목표가 하향"),
                news("적자 우려 확산")
        ));
        assertThat(result.label()).isEqualTo("악재 우세");
        assertThat(result.score()).isLessThanOrEqualTo(-2);
    }

    @Test
    void mixedOrNeutral_isNeutral() {
        var result = service.analyze(List.of(
                news("삼성전자 신고가"),     // +1
                news("일부 부진 우려"),       // -1
                news("신제품 공개 행사")       // 0
        ));
        assertThat(result.label()).isEqualTo("중립");
    }

    // ── 키워드를 부분문자열로 품은 다른 단어 ──

    @Test
    void verbEndingInUryeo_isNotCountedAsConcern() {
        assertThat(service.classifyItem(news("AI 시장 키우려는 삼성전자"))).isEqualTo(ItemSentiment.NEUTRAL);
        assertThat(service.classifyItem(news("새 공장 세우려던 현대차"))).isEqualTo(ItemSentiment.NEUTRAL);
        assertThat(service.classifyItem(news("기술력 내세우려는 네이버"))).isEqualTo(ItemSentiment.NEUTRAL);
    }

    @Test
    void personNameAhnCheolsoo_isNotCountedAsWithdrawal() {
        assertThat(service.classifyItem(news("안철수 의원, 카카오 본사 방문"))).isEqualTo(ItemSentiment.NEUTRAL);
    }

    @Test
    void severalWeeks_isNotCountedAsOrderWin() {
        assertThat(service.classifyItem(news("기아 신차 공개 수주간 연기"))).isEqualTo(ItemSentiment.NEUTRAL);
        assertThat(service.classifyItem(news("수주째 제자리걸음 하는 카카오"))).isEqualTo(ItemSentiment.NEUTRAL);
    }

    @Test
    void falsePositiveWords_doNotChangeAggregateScore() {
        var result = service.analyze(List.of(
                news("AI 시장 키우려는 삼성전자"),
                news("안철수 의원, 삼성전자 방문")
        ));
        assertThat(result.score()).isZero();
        assertThat(result.label()).isEqualTo("중립");
    }

    @Test
    void genuineKeywords_areStillCounted() {
        // 앞말에 붙여 쓴 "우려"는 동사 어미가 아니라 실제 악재 단어다
        for (String title : List.of("관세우려에 흔들", "부채우려 확산", "공급 과잉 우려", "중국 시장 철수", "법안철수 논란")) {
            assertThat(service.classifyItem(news(title))).as(title).isEqualTo(ItemSentiment.NEGATIVE);
        }
        assertThat(service.classifyItem(news("한화에어로스페이스 대규모 수주"))).isEqualTo(ItemSentiment.POSITIVE);
        assertThat(service.classifyItem(news("두산에너빌리티 원전 수주 간담회"))).isEqualTo(ItemSentiment.POSITIVE);
    }

    @Test
    void falsePositiveWord_doesNotHideGenuineKeywordInSameArticle() {
        assertThat(service.classifyItem(news("몸집 키우려다 적자 우려"))).isEqualTo(ItemSentiment.NEGATIVE);
    }
}
