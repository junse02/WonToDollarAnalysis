package sung.eco_analysis.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;
import sung.eco_analysis.config.ApiProperties;
import sung.eco_analysis.dto.NaverNewsApiResponse;
import sung.eco_analysis.dto.NaverNewsItem;

import java.net.URI;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NaverNewsServiceTest {

    @Mock RestTemplate restTemplate;

    private NaverNewsService service(String clientId, String clientSecret) {
        ApiProperties props = new ApiProperties();
        props.getNaver().setClientId(clientId);
        props.getNaver().setClientSecret(clientSecret);
        return new NaverNewsService(restTemplate, props);
    }

    private NaverNewsItem item(String title, String pubDate) {
        NaverNewsItem item = new NaverNewsItem();
        item.setTitle(title);
        item.setPubDate(pubDate);
        return item;
    }

    private void respond(List<NaverNewsItem> items, int total) {
        NaverNewsApiResponse body = new NaverNewsApiResponse();
        body.setItems(items);
        body.setTotal(total);
        when(restTemplate.exchange(any(URI.class), eq(HttpMethod.GET), any(HttpEntity.class),
                eq(NaverNewsApiResponse.class))).thenReturn(ResponseEntity.ok(body));
    }

    @Test
    void 키가_없으면_외부호출없이_빈결과를_반환한다() {
        NaverNewsService s = service(null, null);

        assertThat(s.fetchNews("삼성전자 주가", 10).items()).isEmpty();
        assertThat(s.fetchExchangeRateNews(10)).isEmpty();
        verifyNoInteractions(restTemplate);
    }

    @Test
    void 키가_공백뿐이어도_호출을_건너뛴다() {
        NaverNewsService s = service("id", "  ");

        assertThat(s.fetchNews("환율", 10)).isEqualTo(NaverNewsService.NewsSearch.empty());
        verifyNoInteractions(restTemplate);
    }

    @Test
    void 최신순_조회는_pubDate_내림차순으로_정렬하고_파싱실패는_뒤로_보낸다() {
        respond(List.of(
                item("old", "Mon, 30 Nov 2026 09:00:00 +0900"),
                item("broken", "not a date"),
                item("new", "Wed, 02 Dec 2026 09:00:00 +0900")
        ), 1234);

        NaverNewsService.NewsSearch result = service("id", "secret").fetchNews("환율", 3);

        assertThat(result.items()).extracting(NaverNewsItem::getTitle)
                .containsExactly("new", "old", "broken");
        assertThat(result.total()).isEqualTo(1234);
    }

    @Test
    void 관련도순_조회는_네이버가_준_순서를_보존한다() {
        respond(List.of(
                item("old", "Mon, 30 Nov 2026 09:00:00 +0900"),
                item("new", "Wed, 02 Dec 2026 09:00:00 +0900")
        ), 2);

        NaverNewsService.NewsSearch result = service("id", "secret").fetchNewsByRelevance("NVIDIA", 2);

        assertThat(result.items()).extracting(NaverNewsItem::getTitle).containsExactly("old", "new");
    }

    @Test
    void 외부호출_실패시_빈결과로_폴백한다() {
        when(restTemplate.exchange(any(URI.class), eq(HttpMethod.GET), any(HttpEntity.class),
                eq(NaverNewsApiResponse.class))).thenThrow(new ResourceAccessException("timeout"));

        assertThat(service("id", "secret").fetchNews("환율", 10)).isEqualTo(NaverNewsService.NewsSearch.empty());
    }

    @Test
    void 응답에_items가_없으면_빈결과를_반환한다() {
        respond(null, 0);

        assertThat(service("id", "secret").fetchNews("환율", 10).items()).isEmpty();
    }
}
