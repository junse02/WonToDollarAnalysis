package sung.eco_analysis.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestTemplate;
import sung.eco_analysis.config.ApiProperties;
import sung.eco_analysis.dto.NaverNewsItem;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// GeminiResponse·init()이 패키지 전용이라 서비스와 같은 패키지에 둔다.
@ExtendWith(MockitoExtension.class)
class NewsClassificationServiceTest {

    @Mock RestTemplate restTemplate;

    private final KeywordAnalysisService keywordService = new KeywordAnalysisService();
    private final ObjectMapper objectMapper = new ObjectMapper();

    private NewsClassificationService service(String apiKey) {
        ApiProperties props = new ApiProperties();
        props.getGemini().setApiKey(apiKey);
        NewsClassificationService s =
                new NewsClassificationService(props, keywordService, restTemplate, objectMapper);
        s.init();
        return s;
    }

    private List<NaverNewsItem> items(int n) {
        List<NaverNewsItem> list = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            NaverNewsItem item = new NaverNewsItem();
            item.setTitle("기사 " + i);
            item.setDescription("");
            list.add(item);
        }
        return list;
    }

    // 모델이 돌려주는 JSON 텍스트를 Gemini 응답 구조로 감싼다
    private ResponseEntity<NewsClassificationService.GeminiResponse> gemini(String json) {
        NewsClassificationService.GeminiResponse.Part part = new NewsClassificationService.GeminiResponse.Part();
        part.text = json;
        NewsClassificationService.GeminiResponse.Content content = new NewsClassificationService.GeminiResponse.Content();
        content.parts = List.of(part);
        NewsClassificationService.GeminiResponse.Candidate cand = new NewsClassificationService.GeminiResponse.Candidate();
        cand.content = content;
        NewsClassificationService.GeminiResponse resp = new NewsClassificationService.GeminiResponse();
        resp.candidates = List.of(cand);
        return ResponseEntity.ok(resp);
    }

    private org.mockito.stubbing.OngoingStubbing<ResponseEntity<NewsClassificationService.GeminiResponse>> whenCall() {
        return when(restTemplate.exchange(anyString(), eq(HttpMethod.POST), any(HttpEntity.class),
                eq(NewsClassificationService.GeminiResponse.class)));
    }

    @Test
    void API_키가_비어있으면_비활성화되고_호출하지_않는다() {
        NewsClassificationService s = service("  ");

        assertThat(s.isEnabled()).isFalse();
        assertThat(s.classify(items(3))).isEmpty();
        verifyNoInteractions(restTemplate);
    }

    @Test
    void 허용되지_않은_카테고리_중복_범위밖_인덱스를_걸러낸다() {
        whenCall().thenReturn(gemini("""
                [
                  {"index": 0, "categories": ["달러 강세", "달러 강세", "없는 카테고리"]},
                  {"index": 1, "categories": []},
                  {"index": 2, "categories": null},
                  {"index": 5, "categories": ["달러 약세"]},
                  {"index": -1, "categories": ["달러 약세"]}
                ]
                """));

        Map<Integer, List<String>> result = service("key").classify(items(3));

        assertThat(result).containsOnlyKeys(0, 1, 2);
        assertThat(result.get(0)).containsExactly("달러 강세");
        assertThat(result.get(1)).isEmpty();
        assertThat(result.get(2)).isEmpty();
    }

    @Test
    void 배치를_나누면_두번째_배치_인덱스에_오프셋을_더한다() {
        // 120건 → 100건 + 20건 두 번 호출. 두 번째 배치의 index 50은 슬라이스(20건) 밖이라 무시
        whenCall()
                .thenReturn(gemini("[{\"index\": 0, \"categories\": [\"지정학 리스크\"]}]"))
                .thenReturn(gemini("[{\"index\": 0, \"categories\": [\"달러 약세\"]},"
                        + " {\"index\": 50, \"categories\": [\"달러 강세\"]}]"));

        Map<Integer, List<String>> result = service("key").classify(items(120));

        assertThat(result).containsOnlyKeys(0, 100);
        assertThat(result.get(0)).containsExactly("지정학 리스크");
        assertThat(result.get(100)).containsExactly("달러 약세");
    }

    @Test
    void 클라이언트_오류는_재시도_없이_빈_결과로_폴백한다() {
        whenCall().thenThrow(new HttpClientErrorException(HttpStatus.TOO_MANY_REQUESTS));

        assertThat(service("key").classify(items(2))).isEmpty();
        verify(restTemplate, times(1)).exchange(anyString(), eq(HttpMethod.POST), any(HttpEntity.class),
                eq(NewsClassificationService.GeminiResponse.class));
    }

    @Test
    void 서버_오류_후_재시도에_성공하면_결과를_반환한다() {
        whenCall()
                .thenThrow(new HttpServerErrorException(HttpStatus.SERVICE_UNAVAILABLE))
                .thenReturn(gemini("[{\"index\": 0, \"categories\": [\"인플레이션·물가\"]}]"));

        Map<Integer, List<String>> result = service("key").classify(items(1));

        assertThat(result.get(0)).containsExactly("인플레이션·물가");
        verify(restTemplate, times(2)).exchange(anyString(), eq(HttpMethod.POST), any(HttpEntity.class),
                eq(NewsClassificationService.GeminiResponse.class));
    }

    @Test
    void 빈_응답_텍스트는_빈_결과다() {
        whenCall().thenReturn(gemini(""));

        assertThat(service("key").classify(items(2))).isEmpty();
    }
}
