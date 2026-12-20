package sung.eco_analysis;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import sung.eco_analysis.dto.StockCorrelation;
import sung.eco_analysis.dto.StockQuote;
import sung.eco_analysis.entity.RateHistory;
import sung.eco_analysis.service.ExchangeRateService;
import sung.eco_analysis.service.StockFxCorrelationService;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StockFxCorrelationServiceTest {

    @Mock ExchangeRateService exchangeRateService;
    @InjectMocks StockFxCorrelationService service;

    @Test
    void pearson_perfectPositiveAndNegative() {
        assertThat(StockFxCorrelationService.pearson(List.of(1.0, 2.0, 3.0), List.of(2.0, 4.0, 6.0)))
                .isCloseTo(1.0, org.assertj.core.api.Assertions.within(1e-9));
        assertThat(StockFxCorrelationService.pearson(List.of(1.0, 2.0, 3.0), List.of(6.0, 4.0, 2.0)))
                .isCloseTo(-1.0, org.assertj.core.api.Assertions.within(1e-9));
    }

    @Test
    void pearson_constantSeries_returnsNull() {
        assertThat(StockFxCorrelationService.pearson(List.of(1.0, 1.0, 1.0), List.of(2.0, 4.0, 6.0)))
                .isNull();
    }

    @Test
    void describe_strengthAndDirection() {
        assertThat(StockFxCorrelationService.describe(0.8)).isEqualTo("강한 동행(+)");
        assertThat(StockFxCorrelationService.describe(-0.5)).isEqualTo("뚜렷한 역행(−)");
        assertThat(StockFxCorrelationService.describe(0.1)).isEqualTo("상관 거의 없음");
    }

    private RateHistory rate(int month, int day, double v) {
        return new RateHistory("USD/KRW", v, LocalDateTime.of(2026, month, day, 12, 0));
    }

    private StockQuote quote(List<String> labels, List<Double> closes) {
        return new StockQuote("삼성전자", "005930.KS", "반도체", closes.get(closes.size() - 1), 0.0, 0.0,
                labels, closes, "라벨", 0, List.of(), 0);
    }

    @Test
    void analyze_matchesByLabel_andComputesCorrelation() {
        when(exchangeRateService.getDailyRecentHistory(90)).thenReturn(List.of(
                rate(6, 10, 1300), rate(6, 11, 1310), rate(6, 12, 1320),
                rate(6, 13, 1330), rate(6, 14, 1340)
        ));
        // 환율과 완벽히 동행하는 종가
        StockQuote q = quote(
                List.of("06/10", "06/11", "06/12", "06/13", "06/14"),
                List.of(70000.0, 71000.0, 72000.0, 73000.0, 74000.0));

        List<StockCorrelation> result = service.analyze(List.of(q));

        assertThat(result).hasSize(1);
        StockCorrelation c = result.get(0);
        assertThat(c.isAvailable()).isTrue();
        assertThat(c.getSampleSize()).isEqualTo(5);
        assertThat(c.getCoefficient()).isCloseTo(1.0, org.assertj.core.api.Assertions.within(1e-9));
        assertThat(c.isPositive()).isTrue();
        assertThat(c.getLabel()).isEqualTo("강한 동행(+)");
    }

    @Test
    void analyze_insufficientSample_marksUnavailable() {
        when(exchangeRateService.getDailyRecentHistory(90)).thenReturn(List.of(
                rate(6, 10, 1300), rate(6, 11, 1310)
        ));
        StockQuote q = quote(List.of("06/10", "06/11"), List.of(70000.0, 71000.0));

        List<StockCorrelation> result = service.analyze(List.of(q));

        assertThat(result.get(0).isAvailable()).isFalse();
        assertThat(result.get(0).getCoefficient()).isNull();
    }

    @Test
    void describe_thresholdBoundaries_areInclusive() {
        assertThat(StockFxCorrelationService.describe(0.7)).isEqualTo("강한 동행(+)");
        assertThat(StockFxCorrelationService.describe(0.69)).isEqualTo("뚜렷한 동행(+)");
        assertThat(StockFxCorrelationService.describe(0.4)).isEqualTo("뚜렷한 동행(+)");
        assertThat(StockFxCorrelationService.describe(0.39)).isEqualTo("약한 동행(+)");
        assertThat(StockFxCorrelationService.describe(-0.2)).isEqualTo("약한 역행(−)");
        assertThat(StockFxCorrelationService.describe(-0.19)).isEqualTo("상관 거의 없음");
    }

    private List<RateHistory> fiveDays() {
        return List.of(rate(6, 10, 1300), rate(6, 11, 1310), rate(6, 12, 1320),
                rate(6, 13, 1330), rate(6, 14, 1340));
    }

    private static final List<String> FIVE_LABELS = List.of("06/10", "06/11", "06/12", "06/13", "06/14");

    private StockQuote named(String name, List<String> labels, List<Double> closes) {
        return new StockQuote(name, name, "반도체", closes.isEmpty() ? null : closes.get(closes.size() - 1),
                0.0, 0.0, labels, closes, "라벨", 0, List.of(), 0);
    }

    @Test
    void analyze_exactlyMinSample_isAvailable_butOneFewerIsNot() {
        when(exchangeRateService.getDailyRecentHistory(90)).thenReturn(fiveDays());
        // 06/09는 환율이 없어 제외 → 짝지은 표본은 5건
        StockQuote ok = named("A", List.of("06/09", "06/10", "06/11", "06/12", "06/13", "06/14"),
                List.of(1.0, 10.0, 20.0, 30.0, 40.0, 50.0));
        StockQuote few = named("B", List.of("06/10", "06/11", "06/12", "06/13"),
                List.of(10.0, 20.0, 30.0, 40.0));

        List<StockCorrelation> result = service.analyze(List.of(few, ok));

        StockCorrelation a = result.get(0);
        assertThat(a.getName()).isEqualTo("A");
        assertThat(a.isAvailable()).isTrue();
        assertThat(a.getSampleSize()).isEqualTo(5);
        StockCorrelation b = result.get(1);
        assertThat(b.isAvailable()).isFalse();
        assertThat(b.getSampleSize()).isEqualTo(4);
    }

    @Test
    void analyze_labelAndCloseLengthMismatch_usesShorterLength() {
        when(exchangeRateService.getDailyRecentHistory(90)).thenReturn(fiveDays());
        // 종가가 라벨보다 1건 짧으면 마지막 라벨(06/14)은 짝짓지 않는다 → 4건으로 표본 부족
        StockQuote q = named("A", FIVE_LABELS, List.of(10.0, 20.0, 30.0, 40.0));

        StockCorrelation c = service.analyze(List.of(q)).get(0);

        assertThat(c.isAvailable()).isFalse();
        assertThat(c.getSampleSize()).isEqualTo(4);
    }

    @Test
    void analyze_constantCloses_unavailableButKeepsSampleSize() {
        when(exchangeRateService.getDailyRecentHistory(90)).thenReturn(fiveDays());
        StockQuote flat = named("A", FIVE_LABELS, List.of(70000.0, 70000.0, 70000.0, 70000.0, 70000.0));

        StockCorrelation c = service.analyze(List.of(flat)).get(0);

        assertThat(c.isAvailable()).isFalse();
        assertThat(c.getCoefficient()).isNull();
        assertThat(c.getSampleSize()).isEqualTo(5);
        assertThat(c.getLabel()).isEqualTo("데이터 부족");
    }

    @Test
    void analyze_noQuote_marksUnavailableWithZeroSample() {
        when(exchangeRateService.getDailyRecentHistory(90)).thenReturn(fiveDays());
        StockQuote failed = named("A", List.of(), List.of());

        StockCorrelation c = service.analyze(List.of(failed)).get(0);

        assertThat(c.isAvailable()).isFalse();
        assertThat(c.getSampleSize()).isZero();
    }

    @Test
    void analyze_sortsByAbsoluteStrength_negativeIncluded_unavailableLast() {
        when(exchangeRateService.getDailyRecentHistory(90)).thenReturn(fiveDays());
        StockQuote weak = named("WEAK", FIVE_LABELS, List.of(10.0, 12.0, 9.0, 13.0, 11.0));
        StockQuote strongNeg = named("NEG", FIVE_LABELS, List.of(50.0, 40.0, 30.0, 20.0, 10.0));
        StockQuote none = named("NONE", List.of(), List.of());
        StockQuote mid = named("MID", FIVE_LABELS, List.of(10.0, 30.0, 20.0, 40.0, 30.0));

        List<StockCorrelation> result = service.analyze(List.of(none, weak, mid, strongNeg));

        assertThat(result).extracting(StockCorrelation::getName)
                .containsExactly("NEG", "MID", "WEAK", "NONE");
        assertThat(result.get(0).isPositive()).isFalse();
        assertThat(result.get(0).getLabel()).isEqualTo("강한 역행(−)");
    }
}
