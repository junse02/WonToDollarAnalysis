package sung.eco_analysis.scheduler;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import sung.eco_analysis.service.ExchangeRateService;
import sung.eco_analysis.service.NewsArchiveService;
import sung.eco_analysis.service.SnapshotService;
import sung.eco_analysis.service.StockService;
import sung.eco_analysis.service.StockSnapshotService;

@Component
@RequiredArgsConstructor
@Slf4j
public class RateScheduler {

    private final ExchangeRateService exchangeRateService;
    private final NewsArchiveService newsArchiveService;
    private final SnapshotService snapshotService;
    private final StockService stockService;
    private final StockSnapshotService stockSnapshotService;

    // 앱 시작 시 누락된 과거 데이터 백필 + 오늘 스냅샷 캡처/평가
    // 각 단계는 독립적으로 실행된다: 한 단계(예: 뉴스 저장 중 DB 오류)가 실패해도
    // 나머지 단계는 계속 진행되고, @PostConstruct 예외로 앱 기동 자체가 막히지 않는다.
    @PostConstruct
    public void initHistoricalData() {
        long before = exchangeRateService.getStoredCount();
        log.info("초기 환율 데이터 로드 시작 (기존 저장: {}건)", before);
        runStep("과거 환율 백필", exchangeRateService::fetchAndSaveHistoricalRange);
        runStep("현재 환율 저장", exchangeRateService::fetchAndSaveCurrentRate);
        long after = exchangeRateService.getStoredCount();
        log.info("초기 환율 데이터 로드 완료 (총 {}건, 신규 {}건)", after, after - before);

        // 뉴스 아카이브에 최신 기사 적재 (DB에 누적 → 부트스트랩이 더 긴 히스토리 활용)
        runStep("뉴스 적재", newsArchiveService::ingest);
        runStep("미분류 뉴스 재분류", newsArchiveService::reclassifyPending);  // 키 활성 시

        // 스냅샷: 백필된 과거 환율+뉴스로 소급 생성 → 미평가 건 평가 → 오늘 캡처
        runStep("스냅샷 소급 생성", snapshotService::bootstrapFromHistory);
        runStep("스냅샷 평가", snapshotService::evaluatePending);
        runStep("오늘 스냅샷 캡처", snapshotService::captureToday);

        // 종목 감성 스냅샷: 미평가 건 평가 → 오늘 캡처 (콜드 스타트, 부트스트랩 없음)
        runStep("종목 감성 스냅샷", this::captureStockSentiment);
    }

    // 매 1시간마다 환율 갱신 + 스냅샷 갱신/평가 (단계별 실패 격리)
    @Scheduled(fixedDelay = 3_600_000, initialDelay = 3_600_000)
    public void scheduledRateFetch() {
        log.info("스케줄러: 환율 데이터 갱신");
        runStep("현재 환율 저장", exchangeRateService::fetchAndSaveCurrentRate);
        runStep("뉴스 적재", newsArchiveService::ingest);
        runStep("미분류 뉴스 재분류", newsArchiveService::reclassifyPending);  // 503 등 실패분 재시도 포함
        runStep("스냅샷 평가", snapshotService::evaluatePending);
        runStep("오늘 스냅샷 캡처", snapshotService::captureToday);
        runStep("종목 감성 스냅샷", this::captureStockSentiment);
    }

    // 종목 시세+감성을 스냅샷으로 남기고, 이후 거래일 종가가 확보된 미평가 건을 채점한다.
    private void captureStockSentiment() {
        stockSnapshotService.evaluatePending();
        stockSnapshotService.captureToday(stockService.getTopStocks());
        stockSnapshotService.captureToday(stockService.getTopUsStocks());
    }

    // 한 단계의 예외가 뒤이은 단계를 건너뛰게 하지 않도록 흡수하고 로그만 남긴다.
    private void runStep(String name, Runnable step) {
        try {
            step.run();
        } catch (Exception e) {
            log.warn("스케줄러 단계 실패 [{}]: {}", name, e.getMessage());
        }
    }
}
