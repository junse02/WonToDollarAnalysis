package sung.eco_analysis.scheduler;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import sung.eco_analysis.service.ExchangeRateService;
import sung.eco_analysis.service.NewsArchiveService;
import sung.eco_analysis.service.SnapshotService;
import sung.eco_analysis.service.StockService;
import sung.eco_analysis.service.StockSnapshotService;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RateSchedulerTest {

    @Mock ExchangeRateService exchangeRateService;
    @Mock NewsArchiveService newsArchiveService;
    @Mock SnapshotService snapshotService;
    @Mock StockService stockService;
    @Mock StockSnapshotService stockSnapshotService;
    @InjectMocks RateScheduler scheduler;

    // 뉴스 적재 중 DB 오류가 나도 앱 기동이 실패하지 않고, 뒤 단계(스냅샷·종목)는 그대로 실행돼야 한다.
    @Test
    void initHistoricalData_continuesAfterStepFailure() {
        when(newsArchiveService.ingest()).thenThrow(new IllegalStateException("db down"));
        when(stockService.getTopStocks()).thenReturn(List.of());
        when(stockService.getTopUsStocks()).thenReturn(List.of());

        assertThatCode(() -> scheduler.initHistoricalData()).doesNotThrowAnyException();

        verify(newsArchiveService).reclassifyPending();
        verify(snapshotService).bootstrapFromHistory();
        verify(snapshotService).evaluatePending();
        verify(snapshotService).captureToday();
        verify(stockSnapshotService).evaluatePending();
    }

    // 스냅샷 평가 실패가 같은 주기의 오늘 캡처·종목 스냅샷을 건너뛰게 하면 안 된다.
    @Test
    void scheduledRateFetch_isolatesSnapshotFailure() {
        doThrow(new RuntimeException("boom")).when(snapshotService).evaluatePending();
        when(stockService.getTopStocks()).thenReturn(List.of());
        when(stockService.getTopUsStocks()).thenReturn(List.of());

        assertThatCode(() -> scheduler.scheduledRateFetch()).doesNotThrowAnyException();

        verify(exchangeRateService).fetchAndSaveCurrentRate();
        verify(snapshotService).captureToday();
        verify(stockSnapshotService).evaluatePending();
        verify(stockSnapshotService, times(2)).captureToday(List.of());  // 국내·미국 각 1회
    }

    // 환율 저장이 실패해도 뉴스 적재는 계속된다.
    @Test
    void scheduledRateFetch_continuesAfterRateFailure() {
        doThrow(new RuntimeException("api")).when(exchangeRateService).fetchAndSaveCurrentRate();
        when(stockService.getTopStocks()).thenReturn(List.of());
        when(stockService.getTopUsStocks()).thenReturn(List.of());

        scheduler.scheduledRateFetch();

        verify(newsArchiveService).ingest();
        verify(newsArchiveService).reclassifyPending();
    }
}
