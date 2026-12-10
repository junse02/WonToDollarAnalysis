package sung.eco_analysis.dto;

import lombok.Data;
import org.springframework.web.util.HtmlUtils;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Set;

@Data
public class NaverNewsItem {

    private String title;
    private String description;
    private String link;
    private String pubDate;
    private String originallink;

    // LLM 분류 결과(카테고리 집합). null=미분류(키워드 매칭으로 폴백), 비어 있음=분류했으나 해당 없음.
    // 네이버 API 응답에는 없고, DB 아카이브에서 복원할 때 채워진다.
    private Set<String> categories;

    public String getCleanTitle() {
        return clean(title);
    }

    public String getCleanDescription() {
        return clean(description);
    }

    // 네이버 응답의 강조 태그(<b>)를 지운 뒤 HTML 엔티티(&quot; &amp; &lt; &gt; &apos; &#39; 등)를 모두 복원한다.
    // 태그를 먼저 지워야 기사 원문에 있던 "&lt;b&gt;" 같은 글자가 태그로 오인돼 사라지지 않는다.
    // HtmlUtils는 HTML4 엔티티만 알아 &apos;를 모르므로 같은 문자인 &#39;로 바꿔 함께 복원한다.
    private static String clean(String raw) {
        if (raw == null) return "";
        String noTags = raw.replaceAll("<[^>]+>", "").replace("&apos;", "&#39;");
        return HtmlUtils.htmlUnescape(noTags);
    }

    // "Mon, 16 Jun 2026 10:00:00 +0900" → "2026년 06월 16일 10:00"
    public String getFormattedDate() {
        if (pubDate == null) return "";
        try {
            DateTimeFormatter inputFmt = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss Z", Locale.ENGLISH);
            ZonedDateTime zdt = ZonedDateTime.parse(pubDate.trim(), inputFmt);
            return zdt.format(DateTimeFormatter.ofPattern("yyyy년 MM월 dd일 HH:mm"));
        } catch (Exception e) {
            return pubDate;
        }
    }

    public ZonedDateTime getParsedDate() {
        if (pubDate == null) return null;
        try {
            DateTimeFormatter inputFmt = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss Z", Locale.ENGLISH);
            return ZonedDateTime.parse(pubDate.trim(), inputFmt);
        } catch (Exception e) {
            return null;
        }
    }
}