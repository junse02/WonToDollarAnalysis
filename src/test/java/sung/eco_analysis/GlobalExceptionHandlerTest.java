package sung.eco_analysis;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import sung.eco_analysis.controller.GlobalExceptionHandler;
import sung.eco_analysis.controller.StockWebController;
import sung.eco_analysis.controller.WebController;
import sung.eco_analysis.service.ExchangeRateService;
import sung.eco_analysis.service.KeywordAnalysisService;
import sung.eco_analysis.service.NewsArchiveService;
import sung.eco_analysis.service.SectorSummaryService;
import sung.eco_analysis.service.SnapshotService;
import sung.eco_analysis.service.StockFxCorrelationService;
import sung.eco_analysis.service.StockService;
import sung.eco_analysis.service.StockSnapshotService;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

/** 화면 컨트롤러에서 처리되지 않은 예외가 친절한 에러 페이지로 렌더링되는지 검증한다. */
class GlobalExceptionHandlerTest {

    private static final String FRIENDLY_MESSAGE = "일시적인 오류가 발생했습니다. 잠시 후 다시 시도해 주세요.";

    private final StockService stockService = mock(StockService.class);
    private final ExchangeRateService exchangeRateService = mock(ExchangeRateService.class);

    private final MockMvc mockMvc = MockMvcBuilders
            .standaloneSetup(
                    new WebController(exchangeRateService, mock(NewsArchiveService.class),
                            new KeywordAnalysisService(), mock(SnapshotService.class)),
                    new StockWebController(stockService, mock(StockSnapshotService.class),
                            mock(StockFxCorrelationService.class), mock(SectorSummaryService.class)))
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();

    // 메인 환율 화면의 예외는 기존대로 에러 페이지로 처리된다
    @Test
    void indexFailure_rendersErrorPage() throws Exception {
        when(exchangeRateService.fetchCurrentUsdKrw()).thenThrow(new IllegalStateException("boom"));

        mockMvc.perform(get("/"))
                .andExpect(status().isInternalServerError())
                .andExpect(view().name("error"))
                .andExpect(model().attribute("message", FRIENDLY_MESSAGE));
    }

    // 국내 종목 화면의 예외도 스택트레이스 대신 같은 에러 페이지로 처리된다
    @Test
    void stocksFailure_rendersErrorPage() throws Exception {
        when(stockService.getTopStocks()).thenThrow(new IllegalStateException("boom"));

        mockMvc.perform(get("/stocks"))
                .andExpect(status().isInternalServerError())
                .andExpect(view().name("error"))
                .andExpect(model().attribute("message", FRIENDLY_MESSAGE));
    }

    // 미국 종목 화면의 예외도 같은 에러 페이지로 처리된다
    @Test
    void usStocksFailure_rendersErrorPage() throws Exception {
        when(stockService.getTopUsStocks()).thenThrow(new IllegalStateException("boom"));

        mockMvc.perform(get("/stocks/us"))
                .andExpect(status().isInternalServerError())
                .andExpect(view().name("error"))
                .andExpect(model().attribute("message", FRIENDLY_MESSAGE));
    }
}
