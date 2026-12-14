package sung.eco_analysis.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.web.client.RestTemplate;
import sung.eco_analysis.config.ApiProperties;
import sung.eco_analysis.dto.YahooChartResponse;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 시세 캐시는 스프링 프록시를 거쳐야 동작하므로 실제 컨텍스트에서 검증한다.
 * (같은 클래스 내부 호출로 되돌아가면 @Cacheable이 조용히 무시되어 이 테스트가 실패한다)
 */
@SpringJUnitConfig(StockQuoteCacheTest.Config.class)
class StockQuoteCacheTest {

    private static final int KOREAN_STOCKS = 16;

    @Configuration
    @EnableCaching
    @Import({StockService.class, YahooChartService.class, StockSentimentService.class, NaverNewsService.class})
    static class Config {
        @Bean CacheManager cacheManager() { return new ConcurrentMapCacheManager("stocks", "news"); }
        @Bean RestTemplate restTemplate() { return mock(RestTemplate.class); }
        // 네이버 키가 없으면 외부 호출 없이 빈 뉴스를 돌려준다
        @Bean ApiProperties apiProperties() { return new ApiProperties(); }
    }

    @Autowired StockService stockService;
    @Autowired RestTemplate restTemplate;
    @Autowired CacheManager cacheManager;

    @BeforeEach
    void setUp() {
        reset(restTemplate);
        cacheManager.getCache("stocks").clear();
    }

    @Test
    void repeatedPageViews_reuseCachedQuotes() {
        stubYahoo(chart(70000.0));

        stockService.getTopStocks();
        assertThat(stockService.getTopStocks().get(0).getPrice()).isEqualTo(70000.0);

        verifyYahooCalls(KOREAN_STOCKS);  // 두 번째 조회는 모두 캐시에서 응답
    }

    @Test
    void failedQuotes_areNotCached_soNextViewRecovers() {
        stubYahoo(new YahooChartResponse());  // 결과 없는 응답 = 조회 실패
        assertThat(stockService.getTopStocks().get(0).isAvailable()).isFalse();

        stubYahoo(chart(70000.0));
        assertThat(stockService.getTopStocks().get(0).isAvailable()).isTrue();

        verifyYahooCalls(KOREAN_STOCKS * 2);
    }

    private void stubYahoo(YahooChartResponse body) {
        when(restTemplate.exchange(anyString(), eq(HttpMethod.GET), any(HttpEntity.class),
                eq(YahooChartResponse.class))).thenReturn(ResponseEntity.ok(body));
    }

    private void verifyYahooCalls(int count) {
        verify(restTemplate, times(count)).exchange(anyString(), eq(HttpMethod.GET),
                any(HttpEntity.class), eq(YahooChartResponse.class));
    }

    private static YahooChartResponse chart(double price) {
        YahooChartResponse.Meta meta = new YahooChartResponse.Meta();
        meta.setRegularMarketPrice(price);
        YahooChartResponse.Result result = new YahooChartResponse.Result();
        result.setMeta(meta);
        YahooChartResponse.Chart chart = new YahooChartResponse.Chart();
        chart.setResult(List.of(result));
        YahooChartResponse response = new YahooChartResponse();
        response.setChart(chart);
        return response;
    }
}
