package sung.eco_analysis;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import sung.eco_analysis.dto.StockQuote;
import sung.eco_analysis.entity.StockSnapshot;
import sung.eco_analysis.repository.StockSnapshotRepository;
import sung.eco_analysis.service.StockSnapshotService;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StockSnapshotServiceTest {

    @Mock StockSnapshotRepository snapshotRepository;
    @InjectMocks StockSnapshotService service;

    private StockSnapshot snap(String symbol, LocalDate date, Boolean predictedUp, double price) {
        return new StockSnapshot(symbol, "삼성전자", date, predictedUp == null ? 0 : (predictedUp ? 3 : -3),
                predictedUp, price);
    }

    private StockQuote quote(String symbol, double price, int sentimentScore) {
        return new StockQuote("삼성전자", symbol, "반도체", price, 0.0, 0.0,
                List.of(), List.of(), "라벨", sentimentScore, List.of(), 0);
    }

    // 호재 우세 예측 후 이후 거래일 종가 상승 -> matched=true
    @Test
    void evaluate_predictUp_actualUp_matched() {
        StockSnapshot d0 = snap("005930.KS", LocalDate.of(2026, 6, 10), true, 70000);
        StockSnapshot d1 = snap("005930.KS", LocalDate.of(2026, 6, 11), true, 71000);  // +1.4%
        when(snapshotRepository.findByEvaluatedFalse()).thenReturn(List.of(d0, d1));
        when(snapshotRepository.findAll()).thenReturn(List.of(d0, d1));

        service.evaluatePending();

        assertThat(d0.isEvaluated()).isTrue();
        assertThat(d0.getActualUp()).isTrue();
        assertThat(d0.getMatched()).isTrue();
    }

    // 호재 예측인데 실제 하락 -> matched=false
    @Test
    void evaluate_predictUp_actualDown_notMatched() {
        StockSnapshot d0 = snap("005930.KS", LocalDate.of(2026, 6, 10), true, 70000);
        StockSnapshot d1 = snap("005930.KS", LocalDate.of(2026, 6, 11), true, 68000);  // -2.9%
        when(snapshotRepository.findByEvaluatedFalse()).thenReturn(List.of(d0, d1));
        when(snapshotRepository.findAll()).thenReturn(List.of(d0, d1));

        service.evaluatePending();

        assertThat(d0.isEvaluated()).isTrue();
        assertThat(d0.getActualUp()).isFalse();
        assertThat(d0.getMatched()).isFalse();
    }

    // 중립 예측(null)은 평가돼도 matched는 null (적중률 집계 제외)
    @Test
    void evaluate_neutral_matchedNull() {
        StockSnapshot d0 = snap("005930.KS", LocalDate.of(2026, 6, 10), null, 70000);
        StockSnapshot d1 = snap("005930.KS", LocalDate.of(2026, 6, 11), null, 71000);
        when(snapshotRepository.findByEvaluatedFalse()).thenReturn(List.of(d0, d1));
        when(snapshotRepository.findAll()).thenReturn(List.of(d0, d1));

        service.evaluatePending();

        assertThat(d0.isEvaluated()).isTrue();
        assertThat(d0.getMatched()).isNull();
    }

    // 이후 종가가 보합(±0.5% 미만)뿐이면 평가 보류
    @Test
    void evaluate_flat_staysPending() {
        StockSnapshot d0 = snap("005930.KS", LocalDate.of(2026, 6, 10), true, 70000);
        StockSnapshot d1 = snap("005930.KS", LocalDate.of(2026, 6, 11), true, 70100);  // +0.14%
        when(snapshotRepository.findByEvaluatedFalse()).thenReturn(List.of(d0, d1));
        when(snapshotRepository.findAll()).thenReturn(List.of(d0, d1));

        service.evaluatePending();

        assertThat(d0.isEvaluated()).isFalse();
        assertThat(d0.getMatched()).isNull();
    }

    // 기준 종가가 0원(비정상 시세)이면 등락률을 정의할 수 없어 평가하지 않는다
    @Test
    void evaluate_zeroBasePrice_staysPending() {
        StockSnapshot d0 = snap("005930.KS", LocalDate.of(2026, 6, 10), true, 0);
        StockSnapshot d1 = snap("005930.KS", LocalDate.of(2026, 6, 11), true, 71000);
        when(snapshotRepository.findByEvaluatedFalse()).thenReturn(List.of(d0));
        when(snapshotRepository.findAll()).thenReturn(List.of(d0, d1));

        service.evaluatePending();

        assertThat(d0.isEvaluated()).isFalse();
        assertThat(d0.getActualUp()).isNull();
        verify(snapshotRepository, never()).save(any());
    }

    // 이후 거래일 종가가 0원이면 -100% 하락으로 채점하지 않고 다음 정상 종가로 평가한다
    @Test
    void evaluate_skipsZeroLaterPrice_usesNextValidPrice() {
        StockSnapshot d0 = snap("005930.KS", LocalDate.of(2026, 6, 10), true, 70000);
        StockSnapshot d1 = snap("005930.KS", LocalDate.of(2026, 6, 11), true, 0);       // 비정상 시세
        StockSnapshot d2 = snap("005930.KS", LocalDate.of(2026, 6, 12), true, 71000);   // +1.4%
        when(snapshotRepository.findByEvaluatedFalse()).thenReturn(List.of(d0));
        when(snapshotRepository.findAll()).thenReturn(List.of(d0, d1, d2));

        service.evaluatePending();

        assertThat(d0.isEvaluated()).isTrue();
        assertThat(d0.getActualUp()).isTrue();
        assertThat(d0.getMatched()).isTrue();
    }

    // 오늘 스냅샷은 매시간 덮어쓰는 장중 시세라 종가가 아니다 -> 오늘 값만으로는 채점을 확정하지 않는다
    @Test
    void evaluate_onlyTodayMoved_staysPendingUntilClose() {
        LocalDate today = LocalDate.now();
        StockSnapshot d0 = snap("005930.KS", today.minusDays(1), true, 70000);
        StockSnapshot intraday = snap("005930.KS", today, true, 71000);  // 장중 +1.4%
        when(snapshotRepository.findByEvaluatedFalse()).thenReturn(List.of(d0, intraday));
        when(snapshotRepository.findAll()).thenReturn(List.of(d0, intraday));

        service.evaluatePending();

        assertThat(d0.isEvaluated()).isFalse();
        assertThat(d0.getMatched()).isNull();
        verify(snapshotRepository, never()).save(any());
    }

    // 날짜가 지나 확정된 어제 종가는 바로 채점에 쓴다
    @Test
    void evaluate_yesterdayClose_isUsed() {
        LocalDate today = LocalDate.now();
        StockSnapshot d0 = snap("005930.KS", today.minusDays(2), true, 70000);
        StockSnapshot d1 = snap("005930.KS", today.minusDays(1), true, 69000);  // 종가 -1.4%
        StockSnapshot intraday = snap("005930.KS", today, true, 72000);
        when(snapshotRepository.findByEvaluatedFalse()).thenReturn(List.of(d0));
        when(snapshotRepository.findAll()).thenReturn(List.of(d0, d1, intraday));

        service.evaluatePending();

        assertThat(d0.isEvaluated()).isTrue();
        assertThat(d0.getActualUp()).isFalse();
        assertThat(d0.getMatched()).isFalse();
    }

    // 캡처: 0원 시세는 채점 기준점이 될 수 없어 저장하지 않는다
    @Test
    void capture_skipsZeroPrice() {
        service.captureToday(List.of(quote("005930.KS", 0, 3)));

        verify(snapshotRepository, never()).save(any());
    }

    // 캡처: 신규 종목은 감성 점수에 따른 예측 방향과 함께 저장된다
    @Test
    void capture_savesNewSnapshot_withPredictedDirection() {
        when(snapshotRepository.findBySymbolAndSnapshotDate(anyString(), any()))
                .thenReturn(Optional.empty());

        service.captureToday(List.of(quote("005930.KS", 70000, 3)));  // 호재 우세

        ArgumentCaptor<StockSnapshot> captor = ArgumentCaptor.forClass(StockSnapshot.class);
        verify(snapshotRepository).save(captor.capture());
        StockSnapshot saved = captor.getValue();
        assertThat(saved.getSymbol()).isEqualTo("005930.KS");
        assertThat(saved.getPrice()).isEqualTo(70000);
        assertThat(saved.getPredictedUp()).isTrue();
    }

    // 감성 점수 -> 예측 방향 매핑 (+2↑ 상승, -2↓ 하락, 그 사이 중립)
    @Test
    void predictedDirection_thresholds() {
        assertThat(StockSnapshotService.predictedDirection(2)).isTrue();
        assertThat(StockSnapshotService.predictedDirection(-2)).isFalse();
        assertThat(StockSnapshotService.predictedDirection(1)).isNull();
        assertThat(StockSnapshotService.predictedDirection(-1)).isNull();
    }

    // 감성 추이: 심볼별로 날짜순 점수 시계열을 만든다
    @Test
    void recentSentimentTrends_groupsBySymbolInDateOrder() {
        StockSnapshot a1 = new StockSnapshot("005930.KS", "삼성전자", LocalDate.of(2026, 6, 10), 1, null, 70000);
        StockSnapshot a2 = new StockSnapshot("005930.KS", "삼성전자", LocalDate.of(2026, 6, 11), 3, true, 71000);
        StockSnapshot b1 = new StockSnapshot("000660.KS", "SK하이닉스", LocalDate.of(2026, 6, 10), -2, false, 200000);
        when(snapshotRepository.findBySnapshotDateGreaterThanEqualOrderBySnapshotDateAsc(any()))
                .thenReturn(List.of(a1, b1, a2));

        var trends = service.recentSentimentTrends(30);

        assertThat(trends).containsOnlyKeys("005930.KS", "000660.KS");
        assertThat(trends.get("005930.KS")).hasSize(2);
        assertThat(trends.get("005930.KS").get(0).score()).isEqualTo(1);
        assertThat(trends.get("005930.KS").get(1).score()).isEqualTo(3);
        assertThat(trends.get("000660.KS").get(0).label()).isEqualTo("06/10");
    }

    private StockQuote quoteWithNews(String symbol, double price, int sentimentScore) {
        return new StockQuote("삼성전자", symbol, "반도체", price, 0.0, 0.0,
                List.of(), List.of(), "라벨", sentimentScore,
                List.of(new StockQuote.NewsHeadline("기사", "https://news.example/1", "중립")), 1);
    }

    // 뉴스 조회가 일시 실패(기사 0건)해 점수가 0이어도 오늘 이미 남긴 예측은 지우지 않고 종가만 갱신
    @Test
    void capture_noNews_keepsTodaysPredictionAndUpdatesPrice() {
        StockSnapshot existing = snap("005930.KS", LocalDate.now(), false, 70000);  // 점수 -3, 하락 예측
        when(snapshotRepository.findBySymbolAndSnapshotDate("005930.KS", LocalDate.now()))
                .thenReturn(Optional.of(existing));

        service.captureToday(List.of(quote("005930.KS", 69000, 0)));

        verify(snapshotRepository).save(existing);
        assertThat(existing.getSentimentScore()).isEqualTo(-3);
        assertThat(existing.getPredictedUp()).isFalse();
        assertThat(existing.getPrice()).isEqualTo(69000);
    }

    // 기사가 있는데 호재·악재가 맞서 0점이 된 것은 실제 분석 결과이므로 중립으로 갱신
    @Test
    void capture_neutralNews_overwritesTodaysPrediction() {
        StockSnapshot existing = snap("005930.KS", LocalDate.now(), true, 70000);
        when(snapshotRepository.findBySymbolAndSnapshotDate("005930.KS", LocalDate.now()))
                .thenReturn(Optional.of(existing));

        service.captureToday(List.of(quoteWithNews("005930.KS", 70500, 0)));

        assertThat(existing.getSentimentScore()).isZero();
        assertThat(existing.getPredictedUp()).isNull();
        assertThat(existing.getPrice()).isEqualTo(70500);
    }

    // 오늘 첫 캡처라면 기사가 없어도 가격 시계열을 위해 중립 스냅샷을 남긴다
    @Test
    void capture_noNews_firstCaptureSavesNeutral() {
        when(snapshotRepository.findBySymbolAndSnapshotDate("005930.KS", LocalDate.now()))
                .thenReturn(Optional.empty());

        service.captureToday(List.of(quote("005930.KS", 70000, 0)));

        ArgumentCaptor<StockSnapshot> captor = ArgumentCaptor.forClass(StockSnapshot.class);
        verify(snapshotRepository).save(captor.capture());
        assertThat(captor.getValue().getPredictedUp()).isNull();
        assertThat(captor.getValue().getPrice()).isEqualTo(70000);
    }
}
