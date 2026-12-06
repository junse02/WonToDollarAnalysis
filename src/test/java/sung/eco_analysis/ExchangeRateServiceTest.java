package sung.eco_analysis;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;
import sung.eco_analysis.dto.FrankfurterResponse;
import sung.eco_analysis.dto.FrankfurterTimeSeriesResponse;
import sung.eco_analysis.entity.RateHistory;
import sung.eco_analysis.repository.RateHistoryRepository;
import sung.eco_analysis.service.ExchangeRateService;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ExchangeRateServiceTest {

    @Mock RestTemplate restTemplate;
    @Mock RateHistoryRepository rateHistoryRepository;
    @InjectMocks ExchangeRateService service;

    private RateHistory rate(int month, int day, double v) {
        return new RateHistory("USD/KRW", v, LocalDateTime.of(2026, month, day, 12, 0));
    }

    // 2026-06-26(금)~07-01(수) 구간. 06-27(토)·06-28(일)은 ECB 미발표로 금요일 값이 반복됨.
    @Test
    void getWeekdayDailyHistory_excludesWeekends() {
        when(rateHistoryRepository.findByCurrencyAndRecordedAtAfterOrderByRecordedAt(eq("USD/KRW"), any()))
                .thenReturn(List.of(
                        rate(6, 26, 1536.47), // 금
                        rate(6, 27, 1536.47), // 토 (제외 대상)
                        rate(6, 28, 1536.47), // 일 (제외 대상)
                        rate(6, 29, 1543.75), // 월
                        rate(6, 30, 1550.89), // 화
                        rate(7, 1, 1558.09)   // 수
                ));

        List<RateHistory> result = service.getWeekdayDailyHistory(30);

        // 토·일 2개가 빠져 4개만 남고, 남은 날짜에 주말이 없어야 한다.
        assertThat(result).extracting(h -> h.getRecordedAt().toLocalDate())
                .containsExactly(
                        LocalDate.of(2026, 6, 26),
                        LocalDate.of(2026, 6, 29),
                        LocalDate.of(2026, 6, 30),
                        LocalDate.of(2026, 7, 1));
        assertThat(result).extracting(h -> h.getRecordedAt().getDayOfWeek())
                .noneMatch(d -> d == java.time.DayOfWeek.SATURDAY || d == java.time.DayOfWeek.SUNDAY);
    }

    // 같은 날 여러 번 저장된 경우 차트에는 그 날의 마지막 기록 하나만 남아야 한다.
    @Test
    void getDailyRecentHistory_keepsLastRecordOfEachDay() {
        RateHistory morning = new RateHistory("USD/KRW", 1500.0, LocalDateTime.of(2026, 6, 29, 9, 0));
        RateHistory evening = new RateHistory("USD/KRW", 1510.0, LocalDateTime.of(2026, 6, 29, 21, 0));
        RateHistory nextDay = new RateHistory("USD/KRW", 1520.0, LocalDateTime.of(2026, 6, 30, 9, 0));
        when(rateHistoryRepository.findByCurrencyAndRecordedAtAfterOrderByRecordedAt(eq("USD/KRW"), any()))
                .thenReturn(List.of(morning, evening, nextDay));

        assertThat(service.getDailyRecentHistory(30)).containsExactly(evening, nextDay);
    }

    // 이미 이번 시간대에 기록이 있으면 매시간 스케줄이 중복 저장하지 않는다.
    @Test
    void fetchAndSaveCurrentRate_skipsWhenAlreadySavedThisHour() {
        when(restTemplate.getForObject(anyString(), eq(FrankfurterResponse.class))).thenReturn(latest(1500.0));
        when(rateHistoryRepository.existsByCurrencyAndRecordedAtBetween(eq("USD/KRW"), any(), any())).thenReturn(true);

        service.fetchAndSaveCurrentRate();

        verify(rateHistoryRepository, never()).save(any());
    }

    @Test
    void fetchAndSaveCurrentRate_savesWithinCurrentHourWindow() {
        when(restTemplate.getForObject(anyString(), eq(FrankfurterResponse.class))).thenReturn(latest(1500.0));
        when(rateHistoryRepository.existsByCurrencyAndRecordedAtBetween(eq("USD/KRW"), any(), any())).thenReturn(false);

        service.fetchAndSaveCurrentRate();

        ArgumentCaptor<LocalDateTime> start = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> end = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(rateHistoryRepository).existsByCurrencyAndRecordedAtBetween(eq("USD/KRW"), start.capture(), end.capture());
        // 정각부터 1시간 구간으로 중복을 판정한다.
        assertThat(start.getValue().getMinute()).isZero();
        assertThat(start.getValue().getSecond()).isZero();
        assertThat(end.getValue()).isEqualTo(start.getValue().plusHours(1));

        ArgumentCaptor<RateHistory> saved = ArgumentCaptor.forClass(RateHistory.class);
        verify(rateHistoryRepository).save(saved.capture());
        assertThat(saved.getValue().getRate()).isEqualTo(1500.0);
        assertThat(saved.getValue().getCurrency()).isEqualTo("USD/KRW");
    }

    // API 실패로 현재 환율이 없으면 아무것도 저장하지 않는다(예외 전파 없음).
    @Test
    void fetchAndSaveCurrentRate_apiFailure_savesNothing() {
        when(restTemplate.getForObject(anyString(), eq(FrankfurterResponse.class)))
                .thenThrow(new ResourceAccessException("timeout"));

        service.fetchAndSaveCurrentRate();

        verify(rateHistoryRepository, never()).save(any());
    }

    // 과거 시계열: KRW 값이 없는 날과 이미 저장된 날은 건너뛰고, 나머지는 그 날 정오 시각으로 저장한다.
    @Test
    void fetchAndSaveHistoricalRange_skipsMissingAndExistingDays() {
        Map<String, Map<String, Double>> rates = new LinkedHashMap<>();
        rates.put("2026-06-29", Map.of("KRW", 1543.75)); // 이미 저장됨
        rates.put("2026-06-30", new HashMap<>());        // KRW 없음
        rates.put("2026-07-01", Map.of("KRW", 1558.09)); // 신규
        FrankfurterTimeSeriesResponse response = new FrankfurterTimeSeriesResponse();
        response.setRates(rates);
        when(restTemplate.getForObject(anyString(), eq(FrankfurterTimeSeriesResponse.class))).thenReturn(response);

        LocalDateTime noon0629 = LocalDateTime.of(LocalDate.of(2026, 6, 29), LocalTime.NOON);
        LocalDateTime noon0701 = LocalDateTime.of(LocalDate.of(2026, 7, 1), LocalTime.NOON);
        when(rateHistoryRepository.existsByCurrencyAndRecordedAtBetween(
                "USD/KRW", noon0629.minusHours(12), noon0629.plusHours(12))).thenReturn(true);
        when(rateHistoryRepository.existsByCurrencyAndRecordedAtBetween(
                "USD/KRW", noon0701.minusHours(12), noon0701.plusHours(12))).thenReturn(false);

        service.fetchAndSaveHistoricalRange();

        ArgumentCaptor<RateHistory> saved = ArgumentCaptor.forClass(RateHistory.class);
        verify(rateHistoryRepository).save(saved.capture());
        assertThat(saved.getValue().getRecordedAt()).isEqualTo(noon0701);
        assertThat(saved.getValue().getRate()).isEqualTo(1558.09);
    }

    @Test
    void fetchAndSaveHistoricalRange_apiFailure_doesNotThrow() {
        when(restTemplate.getForObject(anyString(), eq(FrankfurterTimeSeriesResponse.class)))
                .thenThrow(new ResourceAccessException("timeout"));

        service.fetchAndSaveHistoricalRange();

        verify(rateHistoryRepository, never()).save(any());
    }

    private FrankfurterResponse latest(double krw) {
        FrankfurterResponse r = new FrankfurterResponse();
        r.setDate("2026-07-01");
        r.setRates(Map.of("KRW", krw));
        return r;
    }
}
