package sung.eco_analysis;

import org.junit.jupiter.api.Test;
import sung.eco_analysis.dto.NaverNewsItem;
import sung.eco_analysis.dto.RateChangeEvent;
import sung.eco_analysis.entity.RateHistory;
import sung.eco_analysis.service.KeywordAnalysisService;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.offset;

/** 날짜별 환율 변동 원인 분석(analyzeRateChangeEvents)의 경계 동작. */
class RateChangeEventAnalysisTest {

    private final KeywordAnalysisService service = new KeywordAnalysisService();
    private static final LocalDate D1 = LocalDate.of(2026, 6, 15);

    private static RateHistory rate(LocalDate date, int hour, double value) {
        return new RateHistory("USD", value, date.atTime(hour, 0));
    }

    // pubDate를 지정한 뉴스 아이템 (정오 +0900, "EEE, dd MMM yyyy HH:mm:ss Z")
    private static NaverNewsItem newsOn(LocalDate date, String title) {
        String[] months = {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};
        String[] dows = {"Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"};
        NaverNewsItem item = new NaverNewsItem();
        item.setPubDate(String.format("%s, %02d %s %d 12:00:00 +0900",
                dows[date.getDayOfWeek().getValue() - 1], date.getDayOfMonth(),
                months[date.getMonthValue() - 1], date.getYear()));
        item.setTitle(title);
        item.setDescription("");
        return item;
    }

    @Test
    void lessThanTwoDays_noEvents() {
        assertThat(service.analyzeRateChangeEvents(List.of(), List.of())).isEmpty();
        assertThat(service.analyzeRateChangeEvents(List.of(rate(D1, 9, 1400)), List.of())).isEmpty();
    }

    // 0.2% 미만 변동은 노이즈로 제외하고, 넘는 변동만 이벤트가 된다
    @Test
    void changesBelowPointTwoPercent_areSkipped() {
        List<RateHistory> history = List.of(
                rate(D1, 9, 1000.0),
                rate(D1.plusDays(1), 9, 1001.9),   // +0.19% → 제외
                rate(D1.plusDays(2), 9, 1004.0));  // +0.21% → 포함

        List<RateChangeEvent> events = service.analyzeRateChangeEvents(history, List.of());

        assertThat(events).hasSize(1);
        assertThat(events.get(0).getDate()).isEqualTo("2026년 06월 17일");
        assertThat(events.get(0).getChangeAmount()).isCloseTo(2.1, offset(1e-9));
        assertThat(events.get(0).isRateUp()).isTrue();
    }

    // 같은 날 여러 기록이 있으면 마지막 기록이 그 날의 대표 환율이다
    @Test
    void sameDayRecords_useLastRecordOfDay() {
        List<RateHistory> history = List.of(
                rate(D1, 9, 1300.0),
                rate(D1, 15, 1400.0),
                rate(D1.plusDays(1), 9, 1400.0));  // 마지막 기록(1400) 대비 변동 0

        assertThat(service.analyzeRateChangeEvents(history, List.of())).isEmpty();
    }

    // 최근 날짜가 먼저 오고, 최대 10건만 돌려준다
    @Test
    void events_newestFirst_limitedToTen() {
        List<RateHistory> history = new ArrayList<>();
        double value = 1000.0;
        for (int i = 0; i < 13; i++) {  // 12번의 1% 상승
            history.add(rate(D1.plusDays(i), 9, value));
            value *= 1.01;
        }

        List<RateChangeEvent> events = service.analyzeRateChangeEvents(history, List.of());

        assertThat(events).hasSize(10);
        assertThat(events.get(0).getDate()).isEqualTo("2026년 06월 27일");
        assertThat(events.get(9).getDate()).isEqualTo("2026년 06월 18일");
    }

    // 변동일 ±1일 뉴스만 근거로 쓰고, 원인이 실제 방향(상승)과 맞으면 적중으로 본다
    @Test
    void rateUp_withHawkishNewsAroundDate_isMatched() {
        LocalDate day = D1.plusDays(1);
        List<RateHistory> history = List.of(rate(D1, 9, 1400.0), rate(day, 9, 1414.0));  // +1%
        List<NaverNewsItem> news = List.of(
                newsOn(day.minusDays(2), "이틀 전 기사"),
                newsOn(day.minusDays(1), "연준 긴축 우려"),
                newsOn(day, "기준금리 인상 시사"),
                newsOn(day.plusDays(1), "다음 날 기사"),
                newsOn(day.plusDays(2), "이틀 뒤 기사"));

        RateChangeEvent event = service.analyzeRateChangeEvents(history, news).get(0);

        assertThat(event.getRelatedNewsTitles())
                .containsExactlyInAnyOrder("연준 긴축 우려", "기준금리 인상 시사", "다음 날 기사");
        assertThat(event.getTopKeyword()).isEqualTo("연준 긴축·금리 인상");
        assertThat(event.getMatched()).isTrue();
        assertThat(event.getAnalysis()).contains("1.00% 상승").contains("주요 원인");
    }

    // 화면에는 3건만 보이므로 전날 기사가 많아도 변동 당일 기사가 먼저, 그다음 전날·다음 날 순으로 나와야 한다
    @Test
    void relatedNews_showsEventDayFirst_evenWhenPreviousDayHasManyArticles() {
        LocalDate day = D1.plusDays(1);
        List<RateHistory> history = List.of(rate(D1, 9, 1400.0), rate(day, 9, 1414.0));
        List<NaverNewsItem> news = List.of(
                newsOn(day.plusDays(1), "다음 날 기사"),
                newsOn(day, "당일 기사 1"),
                newsOn(day, "당일 기사 2"),
                newsOn(day.minusDays(1), "전날 기사 1"),
                newsOn(day.minusDays(1), "전날 기사 2"),
                newsOn(day.minusDays(1), "전날 기사 3"));

        RateChangeEvent event = service.analyzeRateChangeEvents(history, news).get(0);

        assertThat(event.getRelatedNewsTitles())
                .containsExactly("당일 기사 1", "당일 기사 2", "전날 기사 1");
    }

    // 원인 보도의 방향이 실제 변동(하락)과 반대면 불일치로 판정한다
    @Test
    void rateDown_withHawkishNews_isNotMatched() {
        LocalDate day = D1.plusDays(1);
        List<RateHistory> history = List.of(rate(D1, 9, 1400.0), rate(day, 9, 1386.0));  // -1%

        RateChangeEvent event = service.analyzeRateChangeEvents(
                history, List.of(newsOn(day, "기준금리 인상 시사"))).get(0);

        assertThat(event.isRateUp()).isFalse();
        assertThat(event.getMatched()).isFalse();
        assertThat(event.getAnalysis()).contains("1.00% 하락").contains("다른 요인");
    }

    // 강세·약세 요인이 같은 비중이면 압력 지수처럼 중립이므로, 어느 쪽으로도 적중/불일치를 매기지 않는다
    @Test
    void balancedFactors_predictionIsNeutral() {
        LocalDate day = D1.plusDays(1);
        List<RateHistory> history = List.of(rate(D1, 9, 1400.0), rate(day, 9, 1414.0));  // +1%
        List<NaverNewsItem> news = List.of(newsOn(day, "기준금리 인상 시사"), newsOn(day, "기준금리 인하 시사"));

        RateChangeEvent event = service.analyzeRateChangeEvents(history, news).get(0);

        assertThat(event.getMatched()).isNull();
        assertThat(event.getAnalysis()).contains("다른 요인").doesNotContain("주요 원인");
    }

    // 최다 카테고리 하나가 아니라 가중 합산한 압력 지수의 방향으로 판정한다
    @Test
    void matched_followsWeightedPressure_notMostFrequentCategory() {
        LocalDate day = D1.plusDays(1);
        List<RateHistory> history = List.of(rate(D1, 9, 1400.0), rate(day, 9, 1386.0));  // -1%
        // 강세: 침체 3건 x 1.5 = 4.5 / 약세: 금리 인하 2건 x 3.0 + 수출 호조 2건 x 2.0 = 10
        List<NaverNewsItem> news = List.of(
                newsOn(day, "경기침체 경고"), newsOn(day, "경기침체 신호"), newsOn(day, "경기침체 논란"),
                newsOn(day, "기준금리 인하 시사"), newsOn(day, "기준금리 인하 전망"),
                newsOn(day, "반도체 수출 호조"), newsOn(day, "자동차 수출 호조"));

        RateChangeEvent event = service.analyzeRateChangeEvents(history, news).get(0);

        assertThat(event.getTopKeyword()).isEqualTo("경기침체 우려");
        assertThat(event.getMatched()).isTrue();
    }

    // 관련 뉴스가 없으면 예측 불가(null)이고 방향에 맞는 안내 문구를 쓴다
    @Test
    void noNews_predictionUnavailable() {
        List<RateHistory> history = List.of(rate(D1, 9, 1400.0), rate(D1.plusDays(1), 9, 1386.0));

        RateChangeEvent event = service.analyzeRateChangeEvents(history, List.of()).get(0);

        assertThat(event.getMatched()).isNull();
        assertThat(event.getTopKeyword()).isEqualTo("분석 중");
        assertThat(event.getRelatedNewsTitles()).isEmpty();
        assertThat(event.getAnalysis()).isEqualTo("관련 뉴스를 찾지 못했습니다. 글로벌 달러 약세 흐름이 영향을 준 것으로 보입니다.");
    }
}
