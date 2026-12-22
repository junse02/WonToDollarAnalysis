package sung.eco_analysis;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import sung.eco_analysis.controller.ApiController;
import sung.eco_analysis.dto.NaverNewsItem;
import sung.eco_analysis.entity.RateHistory;
import sung.eco_analysis.service.ExchangeRateService;
import sung.eco_analysis.service.KeywordAnalysisService;
import sung.eco_analysis.service.NewsArchiveService;
import sung.eco_analysis.service.SnapshotService;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ApiControllerTest {

    private final ExchangeRateService exchangeRateService = mock(ExchangeRateService.class);
    private final NewsArchiveService newsArchiveService = mock(NewsArchiveService.class);
    private final SnapshotService snapshotService = mock(SnapshotService.class);

    private final ApiController controller = new ApiController(
            exchangeRateService,
            newsArchiveService,
            new KeywordAnalysisService(),
            snapshotService);

    // 실시간 조회 성공 시 그 값을 그대로 반환하고 저장값은 조회하지 않는다
    @Test
    void currentRate_returnsLiveRate() {
        when(exchangeRateService.fetchCurrentUsdKrw()).thenReturn(1490.0);

        Map<String, Object> body = controller.getCurrentRate().getBody();

        assertThat(body).containsEntry("currency", "USD/KRW").containsEntry("rate", 1490.0);
        verify(exchangeRateService, never()).getLatestStoredRate();
    }

    // 실시간 조회 실패 시 마지막 저장값으로 폴백한다 (메인 화면과 동일한 동작)
    @Test
    void currentRate_liveFailure_fallsBackToStored() {
        when(exchangeRateService.fetchCurrentUsdKrw()).thenReturn(null);
        when(exchangeRateService.getLatestStoredRate())
                .thenReturn(new RateHistory("USD/KRW", 1500.0, LocalDateTime.of(2026, 12, 7, 12, 0)));

        Map<String, Object> body = controller.getCurrentRate().getBody();

        assertThat(body).containsEntry("rate", 1500.0);
    }

    // 실시간·저장값 모두 없으면 rate는 null이고 응답 형식은 유지된다
    @Test
    void currentRate_noLiveNoStored_returnsNullRate() {
        when(exchangeRateService.fetchCurrentUsdKrw()).thenReturn(null);
        when(exchangeRateService.getLatestStoredRate()).thenReturn(null);

        Map<String, Object> body = controller.getCurrentRate().getBody();

        assertThat(body).containsOnlyKeys("currency", "rate");
        assertThat(body.get("rate")).isNull();
    }

    // 뉴스 적재가 DB 오류로 실패해도 500 대신 이미 저장된 기사로 분석 결과를 반환한다
    @Test
    void analysis_ingestFailure_usesArchivedNews() {
        NaverNewsItem item = new NaverNewsItem();
        item.setTitle("미 연준 금리 인상 시사");
        when(newsArchiveService.ingest()).thenThrow(new DataIntegrityViolationException("duplicate link"));
        when(newsArchiveService.getLatestNews(100)).thenReturn(List.of(item));
        when(snapshotService.getAccuracyStats()).thenReturn(new int[]{0, 0});

        Map<String, Object> body = controller.getAnalysis().getBody();

        assertThat(body).containsEntry("newsCount", 1).containsEntry("pressureIndex", 100);
    }
}
