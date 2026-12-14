package sung.eco_analysis.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import sung.eco_analysis.dto.YahooChartResponse;

/**
 * Yahoo Finance 일별 시세 조회 (무인증).
 * <p>{@link StockService}와 분리된 빈이어야 한다: @Cacheable은 프록시를 거친 호출에만 적용되므로,
 * 같은 클래스 안에서 호출하면 캐시가 무시되어 페이지를 열 때마다 전 종목을 다시 조회하게 된다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class YahooChartService {

    private final RestTemplate restTemplate;

    // 3개월(약 60거래일) 일별 시세 → 차트에서 30/90일 전환 가능
    private static final String YAHOO_CHART = "https://query1.finance.yahoo.com/v8/finance/chart/%s?range=3mo&interval=1d";

    @Cacheable(value = "stocks", key = "#symbol", unless = "#result == null")
    public YahooChartResponse.Result fetchChart(String symbol) {
        String url = String.format(YAHOO_CHART, symbol);
        try {
            // Yahoo는 User-Agent 없는 요청을 차단할 수 있어 명시
            HttpHeaders headers = new HttpHeaders();
            headers.set("User-Agent", "Mozilla/5.0 (compatible; EcoAnalysis/1.0)");
            YahooChartResponse resp = restTemplate.exchange(
                    url, HttpMethod.GET, new HttpEntity<>(headers), YahooChartResponse.class).getBody();
            if (resp != null && resp.getChart() != null
                    && resp.getChart().getResult() != null
                    && !resp.getChart().getResult().isEmpty()) {
                return resp.getChart().getResult().get(0);
            }
        } catch (Exception e) {
            log.warn("Yahoo 시세 조회 실패 {}: {}", symbol, e.getMessage());
        }
        return null;
    }
}
