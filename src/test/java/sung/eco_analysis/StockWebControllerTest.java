package sung.eco_analysis;

import org.junit.jupiter.api.Test;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.ui.Model;
import sung.eco_analysis.controller.StockWebController;
import sung.eco_analysis.dto.SectorSummary;
import sung.eco_analysis.dto.StockCorrelation;
import sung.eco_analysis.dto.StockQuote;
import sung.eco_analysis.service.SectorSummaryService;
import sung.eco_analysis.service.StockFxCorrelationService;
import sung.eco_analysis.service.StockService;
import sung.eco_analysis.service.StockSnapshotService;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SuppressWarnings("unchecked")
class StockWebControllerTest {

    private final StockService stockService = mock(StockService.class);
    private final StockSnapshotService stockSnapshotService = mock(StockSnapshotService.class);
    private final StockFxCorrelationService correlationService = mock(StockFxCorrelationService.class);
    // 섹터 집계는 외부 의존성이 없으므로 실제 객체 사용
    private final SectorSummaryService sectorSummaryService = new SectorSummaryService();

    private final StockWebController controller = new StockWebController(
            stockService, stockSnapshotService, correlationService, sectorSummaryService);

    private StockQuote quote(String name, String symbol, String sector, Double changePercent, int buzz) {
        Double price = changePercent == null ? null : 100.0;
        Double changeAmount = changePercent == null ? null : changePercent;
        return new StockQuote(name, symbol, sector, price, changeAmount, changePercent,
                List.of(), List.of(), "중립", 0, List.of(), buzz);
    }

    // 국내 페이지: 적중률 반올림, 상관 분석 포함, 강세·관심 1위 섹터를 각각 고른다
    @Test
    void domesticPage_buildsAccuracyCorrelationAndTopSectors() {
        List<StockQuote> stocks = List.of(
                quote("삼성전자", "005930.KS", "반도체", 1.0, 500),
                quote("한화에어로", "012450.KS", "방산", 3.0, 100),
                quote("두산에너빌리티", "034020.KS", "원자력", -2.0, 900));
        when(stockService.getTopStocks()).thenReturn(stocks);
        when(stockSnapshotService.getAccuracyStats(any(Set.class))).thenReturn(new int[]{2, 3});
        when(stockSnapshotService.recentSentimentTrends(30)).thenReturn(Map.of());
        when(correlationService.analyze(stocks)).thenReturn(List.of(
                new StockCorrelation("삼성전자", "005930.KS", true, 0.5, 20, "약한 동행", true)));

        Model model = new ExtendedModelMap();
        String view = controller.stocks(model);

        assertThat(view).isEqualTo("stocks");
        assertThat(model.getAttribute("accuracyAvailable")).isEqualTo(true);
        assertThat(model.getAttribute("accuracyPercent")).isEqualTo(67L);  // 2/3 = 66.7% → 67
        assertThat(model.getAttribute("anyCorrelation")).isEqualTo(true);
        assertThat(((SectorSummary) model.getAttribute("topStrongSector")).getSector()).isEqualTo("방산");
        assertThat(((SectorSummary) model.getAttribute("topPopularSector")).getSector()).isEqualTo("원자력");
        assertThat(model.getAttribute("maxBuzz")).isEqualTo(900L);
        assertThat(model.getAttribute("currency")).isEqualTo("KRW");
        assertThat(model.getAttribute("otherMarketUrl")).isEqualTo("/stocks/us");
        assertThat(model.getAttribute("anyAvailable")).isEqualTo(true);
    }

    // 미국 페이지: 환율 상관 분석을 호출하지 않고 빈 목록으로 채운다
    @Test
    void usPage_skipsCorrelation() {
        List<StockQuote> stocks = List.of(quote("Apple", "AAPL", "빅테크", 0.5, 10));
        when(stockService.getTopUsStocks()).thenReturn(stocks);
        when(stockSnapshotService.getAccuracyStats(any(Set.class))).thenReturn(new int[]{1, 1});
        when(stockSnapshotService.recentSentimentTrends(30)).thenReturn(Map.of());

        Model model = new ExtendedModelMap();
        String view = controller.usStocks(model);

        assertThat(view).isEqualTo("stocks");
        verify(correlationService, never()).analyze(any());
        assertThat((List<StockCorrelation>) model.getAttribute("correlations")).isEmpty();
        assertThat(model.getAttribute("anyCorrelation")).isEqualTo(false);
        assertThat(model.getAttribute("currency")).isEqualTo("USD");
        assertThat(model.getAttribute("otherMarketUrl")).isEqualTo("/stocks");
        assertThat(model.getAttribute("accuracyPercent")).isEqualTo(100L);
    }

    // 시세·뉴스·평가 표본이 모두 없으면 1위 섹터는 null, 적중률은 "산출 중"(0으로 나누지 않음)
    @Test
    void noPriceNoBuzzNoEvaluation_yieldsNullTopsAndUnavailableAccuracy() {
        List<StockQuote> stocks = List.of(
                quote("삼성전자", "005930.KS", "반도체", null, 0),
                quote("SK하이닉스", "000660.KS", "반도체", null, 0));
        when(stockService.getTopStocks()).thenReturn(stocks);
        when(stockSnapshotService.getAccuracyStats(any(Set.class))).thenReturn(new int[]{0, 0});
        when(stockSnapshotService.recentSentimentTrends(30)).thenReturn(Map.of());
        when(correlationService.analyze(stocks)).thenReturn(List.of());

        Model model = new ExtendedModelMap();
        controller.stocks(model);

        assertThat(model.getAttribute("accuracyAvailable")).isEqualTo(false);
        assertThat(model.getAttribute("accuracyPercent")).isEqualTo(0L);  // 삼항 연산자로 long 승격
        assertThat(model.getAttribute("sectorSummaryAvailable")).isEqualTo(true);
        assertThat(model.getAttribute("topStrongSector")).isNull();
        assertThat(model.getAttribute("topPopularSector")).isNull();
        assertThat(model.getAttribute("anyAvailable")).isEqualTo(false);
        assertThat(model.getAttribute("anyCorrelation")).isEqualTo(false);
    }
}
