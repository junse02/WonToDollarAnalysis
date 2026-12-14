package sung.eco_analysis;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestTemplate;
import sung.eco_analysis.dto.NaverNewsItem;
import sung.eco_analysis.dto.StockQuote;
import sung.eco_analysis.dto.YahooChartResponse;
import sung.eco_analysis.service.NaverNewsService;
import sung.eco_analysis.service.StockSentimentService;
import sung.eco_analysis.service.StockService;
import sung.eco_analysis.service.YahooChartService;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StockServiceTest {

    @Mock RestTemplate restTemplate;
    @Mock NaverNewsService naverNewsService;

    // 감성 서비스는 외부 의존성이 없어 실제 객체 사용
    private final StockSentimentService sentimentService = new StockSentimentService();

    private YahooChartResponse chartResponse(double price, double prevClose) {
        YahooChartResponse resp = new YahooChartResponse();
        YahooChartResponse.Chart chart = new YahooChartResponse.Chart();
        YahooChartResponse.Result res = new YahooChartResponse.Result();
        YahooChartResponse.Meta meta = new YahooChartResponse.Meta();
        meta.setRegularMarketPrice(price);
        meta.setChartPreviousClose(prevClose);
        res.setMeta(meta);
        res.setTimestamp(List.of(1718000000L, 1718086400L));
        YahooChartResponse.Indicators ind = new YahooChartResponse.Indicators();
        YahooChartResponse.Quote q = new YahooChartResponse.Quote();
        q.setClose(Arrays.asList(prevClose, price));
        ind.setQuote(List.of(q));
        res.setIndicators(ind);
        chart.setResult(List.of(res));
        resp.setChart(chart);
        return resp;
    }

    private NaverNewsItem news(String title) {
        NaverNewsItem item = new NaverNewsItem();
        item.setTitle(title);
        item.setDescription("");
        item.setLink("http://example.com");
        return item;
    }

    @Test
    void getTopStocks_buildsQuotesFromYahooAndNews() {
        StockService stockService = new StockService(new YahooChartService(restTemplate), naverNewsService, sentimentService);

        when(restTemplate.exchange(anyString(), eq(HttpMethod.GET), any(HttpEntity.class),
                eq(YahooChartResponse.class)))
                .thenReturn(ResponseEntity.ok(chartResponse(70000.0, 69000.0)));
        when(naverNewsService.fetchNews(anyString(), anyInt()))
                .thenReturn(new NaverNewsService.NewsSearch(
                        List.of(news("신고가 경신"), news("호실적 기대")), 1234));

        List<StockQuote> stocks = stockService.getTopStocks();

        assertThat(stocks).hasSize(16);  // 대형주 + 테마 대표주(반도체·2차전지·방산·원자력 등)
        StockQuote first = stocks.get(0);
        assertThat(first.isAvailable()).isTrue();
        assertThat(first.getPrice()).isEqualTo(70000.0);
        assertThat(first.getChangeAmount()).isEqualTo(1000.0);  // 70000 - 69000
        assertThat(first.isUp()).isTrue();
        assertThat(first.getChartData()).containsExactly(69000.0, 70000.0);
        assertThat(first.getHeadlines()).isNotEmpty();
        assertThat(first.getSector()).isEqualTo("반도체");   // 섹터 매핑
        assertThat(first.getNewsBuzz()).isEqualTo(1234);     // 관심도(전체 검색 건수)
    }

    @Test
    void getTopUsStocks_buildsTenUsdQuotes() {
        StockService stockService = new StockService(new YahooChartService(restTemplate), naverNewsService, sentimentService);

        when(restTemplate.exchange(anyString(), eq(HttpMethod.GET), any(HttpEntity.class),
                eq(YahooChartResponse.class)))
                .thenReturn(ResponseEntity.ok(chartResponse(200.0, 195.0)));
        // 미국 종목은 관련도순(sim) 경로를 사용
        when(naverNewsService.fetchNewsByRelevance(anyString(), anyInt()))
                .thenReturn(new NaverNewsService.NewsSearch(List.of(news("신고가 경신")), 500));

        List<StockQuote> stocks = stockService.getTopUsStocks();

        assertThat(stocks).hasSize(14);   // 대형주 + 테마 대표주(양자컴퓨팅·AI반도체 등)
        StockQuote first = stocks.get(0);
        assertThat(first.getSymbol()).isEqualTo("AAPL");   // 접미사 없는 미국 티커
        assertThat(first.getPrice()).isEqualTo(200.0);
        assertThat(first.getChangeAmount()).isEqualTo(5.0);
        assertThat(first.getHeadlines()).isNotEmpty();
        // 양자컴퓨팅 테마 종목이 포함된다
        assertThat(stocks).anyMatch(s -> "IONQ".equals(s.getSymbol()) && "양자컴퓨팅".equals(s.getSector()));
    }

    /** 첫 번째 종목만 확인하는 시나리오용: Yahoo 응답 하나로 국내 종목을 만든다. */
    private StockQuote firstDomesticQuote(YahooChartResponse resp) {
        StockService stockService = new StockService(new YahooChartService(restTemplate), naverNewsService, sentimentService);
        when(restTemplate.exchange(anyString(), eq(HttpMethod.GET), any(HttpEntity.class),
                eq(YahooChartResponse.class)))
                .thenReturn(ResponseEntity.ok(resp));
        when(naverNewsService.fetchNews(anyString(), anyInt()))
                .thenReturn(new NaverNewsService.NewsSearch(List.of(), 0));
        return stockService.getTopStocks().get(0);
    }

    @Test
    void nullCloses_areSkipped_andLabelsUseKstDate() {
        YahooChartResponse resp = chartResponse(72000.0, 0.0);
        YahooChartResponse.Result res = resp.getChart().getResult().get(0);
        // 2024-06-10 00:00 UTC = 06/10 09:00 KST, 이후 하루 간격. 가운데 날은 휴장(null 종가)
        res.setTimestamp(List.of(1717977600L, 1718064000L, 1718150400L));
        res.getIndicators().getQuote().get(0).setClose(Arrays.asList(70000.0, null, 71000.0));

        StockQuote q = firstDomesticQuote(resp);

        assertThat(q.getChartLabels()).containsExactly("06/10", "06/12");
        assertThat(q.getChartData()).containsExactly(70000.0, 71000.0);
        // 전일 대비는 시계열의 마지막 직전 종가(70000) 기준
        assertThat(q.getChangeAmount()).isEqualTo(2000.0);
        assertThat(q.getChangePercent()).isCloseTo(2000.0 / 70000.0 * 100,
                org.assertj.core.api.Assertions.within(1e-9));
    }

    @Test
    void singleClose_fallsBackToMetaPreviousClose() {
        YahooChartResponse resp = chartResponse(70000.0, 72000.0);
        YahooChartResponse.Result res = resp.getChart().getResult().get(0);
        res.setTimestamp(List.of(1718064000L));
        res.getIndicators().getQuote().get(0).setClose(List.of(70000.0));

        StockQuote q = firstDomesticQuote(resp);

        assertThat(q.getChangeAmount()).isEqualTo(-2000.0);   // 70000 - meta.chartPreviousClose(72000)
        assertThat(q.isUp()).isFalse();
    }

    @Test
    void missingSeries_andNoPreviousClose_keepsPriceWithoutChange() {
        YahooChartResponse resp = chartResponse(70000.0, 0.0);
        YahooChartResponse.Result res = resp.getChart().getResult().get(0);
        res.getMeta().setChartPreviousClose(null);
        res.setIndicators(null);   // 시계열 없이 현재가만 온 응답

        StockQuote q = firstDomesticQuote(resp);

        assertThat(q.isAvailable()).isTrue();
        assertThat(q.getPrice()).isEqualTo(70000.0);
        assertThat(q.getChartData()).isEmpty();
        assertThat(q.getChangeAmount()).isNull();
        assertThat(q.getChangePercent()).isNull();
        assertThat(q.isUp()).isFalse();
    }

    @Test
    void zeroPreviousClose_changePercentIsNull_notInfinity() {
        YahooChartResponse resp = chartResponse(70000.0, 0.0);   // 종가 시계열 [0.0, 70000.0]

        StockQuote q = firstDomesticQuote(resp);

        assertThat(q.getChangeAmount()).isEqualTo(70000.0);
        assertThat(q.getChangePercent()).isNull();   // 0으로 나누지 않음
        assertThat(q.isAbruptMove()).isFalse();
    }

    @Test
    void getTopStocks_yahooFailure_marksUnavailable_butKeepsNews() {
        StockService stockService = new StockService(new YahooChartService(restTemplate), naverNewsService, sentimentService);

        when(restTemplate.exchange(anyString(), eq(HttpMethod.GET), any(HttpEntity.class),
                eq(YahooChartResponse.class)))
                .thenThrow(new RuntimeException("yahoo down"));
        when(naverNewsService.fetchNews(anyString(), anyInt()))
                .thenReturn(new NaverNewsService.NewsSearch(List.of(news("종목 관련 뉴스")), 42));

        List<StockQuote> stocks = stockService.getTopStocks();

        assertThat(stocks).hasSize(16);
        assertThat(stocks.get(0).isAvailable()).isFalse();      // 시세 실패
        assertThat(stocks.get(0).getPrice()).isNull();
        assertThat(stocks.get(0).getHeadlines()).isNotEmpty();  // 뉴스는 유지
    }
}
