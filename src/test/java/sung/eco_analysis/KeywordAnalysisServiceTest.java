package sung.eco_analysis;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import sung.eco_analysis.dto.AnalysisSummary;
import sung.eco_analysis.dto.NaverNewsItem;
import sung.eco_analysis.service.KeywordAnalysisService;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class KeywordAnalysisServiceTest {

    private final KeywordAnalysisService service = new KeywordAnalysisService();

    // pubDate를 지정한 뉴스 아이템 생성 (정오 +0900)
    private NaverNewsItem newsOn(LocalDate date, String title) {
        NaverNewsItem item = new NaverNewsItem();
        // "EEE, dd MMM yyyy HH:mm:ss Z" 형식 (영어 로케일)
        String[] months = {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};
        String[] dows = {"Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"};
        String dow = dows[date.getDayOfWeek().getValue() - 1];
        item.setPubDate(String.format("%s, %02d %s %d 12:00:00 +0900",
                dow, date.getDayOfMonth(), months[date.getMonthValue() - 1], date.getYear()));
        item.setTitle(title);
        item.setDescription("");
        return item;
    }

    // 날짜별 윈도우가 '당일 뉴스'로 구분돼, 강세일과 약세일의 지수 부호가 갈린다(변별력)
    @Test
    void historicalIndex_distinguishesDaysByOwnNews() {
        LocalDate hawkishDay = LocalDate.of(2026, 6, 18);
        LocalDate dovishDay = LocalDate.of(2026, 6, 19);

        List<NaverNewsItem> news = List.of(
                newsOn(hawkishDay, "연준 긴축 기조 강화, 기준금리 인상 시사"),
                newsOn(dovishDay, "연준 완화 피벗 기대, 금리인하 전망")
        );

        Map<LocalDate, Integer> idx = service.computeHistoricalPressureIndex(news);

        assertThat(idx.get(hawkishDay)).isGreaterThan(0);   // 달러 강세 우위
        assertThat(idx.get(dovishDay)).isLessThan(0);       // 달러 약세 우위
    }

    // 당일 뉴스(가중치 1.0)가 직전일 뉴스(가중치 0.6)를 이겨 지수 부호를 지배한다
    @Test
    void historicalIndex_currentDayDominatesPreviousDay() {
        LocalDate prevDay = LocalDate.of(2026, 6, 18);
        LocalDate targetDay = LocalDate.of(2026, 6, 19);

        // 직전일엔 강세 기사 1건, 당일엔 약세 기사 1건 -> 당일 가중치가 커 약세로 판정돼야 한다
        List<NaverNewsItem> news = List.of(
                newsOn(prevDay, "연준 긴축 기조"),
                newsOn(targetDay, "연준 완화 피벗")
        );

        Map<LocalDate, Integer> idx = service.computeHistoricalPressureIndex(news);

        assertThat(idx.get(targetDay)).isLessThan(0);  // 당일(약세)이 직전일(강세)을 압도
    }

    // 미래 기사는 지수에 반영되지 않는다(룩어헤드 방지)
    @Test
    void historicalIndex_ignoresFutureNews() {
        LocalDate targetDay = LocalDate.of(2026, 6, 18);
        LocalDate nextDay = LocalDate.of(2026, 6, 19);

        // 당일엔 강세 기사, 다음 날엔 강한 약세 기사 -> 당일 지수는 강세(>0)로 유지돼야 한다
        List<NaverNewsItem> news = List.of(
                newsOn(targetDay, "연준 긴축 기조"),
                newsOn(nextDay, "연준 완화 피벗, 금리인하")
        );

        Map<LocalDate, Integer> idx = service.computeHistoricalPressureIndex(news);

        assertThat(idx.get(targetDay)).isGreaterThan(0);  // 다음 날 약세 기사에 오염되지 않음
    }

    // LLM 분류 결과(categories)가 있으면 키워드 매칭을 무시하고 그 결과를 사용한다.
    // 부정문("긴축 우려 해소")은 키워드로는 오탐되지만, 분류 결과가 빈 집합이면 0으로 집계된다.
    @Test
    void analyze_usesClassifiedCategories_overKeywordMatch() {
        NaverNewsItem negated = new NaverNewsItem();
        negated.setTitle("연준 긴축 우려 해소, 금리인상 가능성 낮다");  // 키워드론 '긴축'+'금리인상' 매칭
        negated.setDescription("");
        negated.setCategories(Set.of());  // LLM: 해당 원인 없음

        Map<String, Integer> counts = service.analyzeKeywords(List.of(negated));

        assertThat(counts.get("연준 긴축·금리 인상")).isZero();
        assertThat(counts.get("연준 완화·금리 인하")).isZero();
    }

    // 지수가 정확히 ±10이면 예측은 중립(null)이므로 라벨도 '중립'이어야 한다.
    // (화면 배지 색도 >10 / <-10 기준이라, 라벨만 '우위'로 나오면 회색 배지에 방향 라벨이 붙는다)
    @Test
    void pressureLabel_boundaryTenIsNeutral_consistentWithPrediction() {
        // 강세: 긴축 3건×3.0 + 지정학 1건×2.0 = 11, 약세: 완화 3건×3.0 = 9 → (11-9)/20 = +10
        Map<String, Integer> plusTen = Map.of(
                "연준 긴축·금리 인상", 3, "지정학 리스크", 1, "연준 완화·금리 인하", 3);
        // 강세: 9, 약세: 완화 9 + 수출 호조 1건×2.0 = 11 → -10
        Map<String, Integer> minusTen = Map.of(
                "연준 긴축·금리 인상", 3, "연준 완화·금리 인하", 3, "무역·수출 호조", 1);

        AnalysisSummary up = service.buildAnalysisSummary(plusTen, 0, 0);
        AnalysisSummary down = service.buildAnalysisSummary(minusTen, 0, 0);

        assertThat(up.getPressureIndex()).isEqualTo(10);
        assertThat(service.predictedDirection(10)).isNull();
        assertThat(up.getPressureLabel()).isEqualTo("중립 / 혼조");

        assertThat(down.getPressureIndex()).isEqualTo(-10);
        assertThat(service.predictedDirection(-10)).isNull();
        assertThat(down.getPressureLabel()).isEqualTo("중립 / 혼조");
    }

    // 중립 경계를 넘으면 예측 방향과 같은 쪽 라벨, ±40 이상은 '강한' 라벨
    @Test
    void pressureLabel_followsPredictedDirectionBeyondNeutral() {
        // 강세 긴축 1건(3.0) vs 약세 수출 호조 1건(2.0) → (3-2)/5 = +20
        AnalysisSummary mildUp = service.buildAnalysisSummary(
                Map.of("연준 긴축·금리 인상", 1, "무역·수출 호조", 1), 0, 0);
        AnalysisSummary strongUp = service.buildAnalysisSummary(Map.of("연준 긴축·금리 인상", 1), 0, 0);
        AnalysisSummary strongDown = service.buildAnalysisSummary(Map.of("연준 완화·금리 인하", 1), 0, 0);

        assertThat(mildUp.getPressureIndex()).isEqualTo(20);
        assertThat(mildUp.getPressureLabel()).isEqualTo("달러 강세 우위 (원화 약세)");
        assertThat(strongUp.getPressureLabel()).isEqualTo("강한 달러 강세 압력 (원화 약세 심화)");
        assertThat(strongDown.getPressureLabel()).isEqualTo("강한 달러 약세 압력 (원화 강세 심화)");
    }

    // 분류 결과의 카테고리는 본문에 키워드가 없어도 집계된다(문맥 기반 분류).
    @Test
    void analyze_countsClassifiedCategory_withoutKeyword() {
        NaverNewsItem item = new NaverNewsItem();
        item.setTitle("물가 관련 직접 키워드 없는 제목");
        item.setDescription("");
        item.setCategories(Set.of("인플레이션·물가"));  // LLM이 문맥으로 분류

        Map<String, Integer> counts = service.analyzeKeywords(List.of(item));

        assertThat(counts.get("인플레이션·물가")).isEqualTo(1);
    }

    // "분위기"는 "위기"를 품고 있지만 지정학 리스크가 아니다 → 달러 강세 요인으로 집계되면 안 된다
    @Test
    void keywordFallback_moodWord_isNotGeopoliticalCrisis() {
        NaverNewsItem item = newsOn(LocalDate.of(2026, 6, 18), "관망 분위기 속 환율 보합");

        Map<String, Integer> counts = service.analyzeKeywords(List.of(item));

        assertThat(counts.get("지정학 리스크")).isZero();
        assertThat(service.computePressureIndex(counts)).isZero();
    }

    // 같은 기사에 진짜 "위기"가 따로 있으면 여전히 지정학 리스크로 잡는다
    @Test
    void keywordFallback_realCrisisBesideMoodWord_stillMatches() {
        NaverNewsItem item = newsOn(LocalDate.of(2026, 6, 18), "위기 고조에 시장 분위기 냉각");

        Map<String, Integer> counts = service.analyzeKeywords(List.of(item));

        assertThat(counts.get("지정학 리스크")).isEqualTo(1);
    }

    // "외국인 투자자"는 주체일 뿐이라, 파는 기사까지 키워드 "외국인 투자"에 걸려 자금 '유입'으로 잡히면 안 된다
    @ParameterizedTest
    @ValueSource(strings = {"외국인 투자자 순매도에 환율 급등", "외국인 투자자들이 코스피서 2조원 매도",
            "외국인 투자자금 이탈 가속"})
    void keywordFallback_foreignInvestorSelling_isNotInflow(String title) {
        Map<String, Integer> counts = service.analyzeKeywords(
                List.of(newsOn(LocalDate.of(2026, 6, 18), title)));

        assertThat(counts.get("외국인 자금 유입")).isZero();
        assertThat(service.computePressureIndex(counts)).isZero();
    }

    // 실제로 사들이거나 자금이 들어온 기사는 "투자자"·조사가 끼어 있어도 계속 유입으로 잡는다
    @ParameterizedTest
    @ValueSource(strings = {"외국인 투자자 순매수 전환", "외국인 투자자들이 순매수 지속", "외국인 투자자의 매수 확대",
            "외국인 투자자금 유입", "외국인 투자 확대", "외국인 순매수"})
    void keywordFallback_foreignInvestorBuying_isInflow(String title) {
        Map<String, Integer> counts = service.analyzeKeywords(
                List.of(newsOn(LocalDate.of(2026, 6, 18), title)));

        assertThat(counts.get("외국인 자금 유입")).isEqualTo(1);
        assertThat(service.computePressureIndex(counts)).isNegative();
    }

    // 기사에서 가장 흔한 띄어쓴 표기("금리 인상")도 붙여 쓴 "금리인상"·"기준금리 인상"과 똑같이 잡아야 한다
    @ParameterizedTest
    @ValueSource(strings = {"美 연준, 금리 인상 시사", "한은 금리인상 전망", "기준금리 인상 단행", "기준금리인상 단행"})
    void keywordFallback_rateHikeSpellings_countAsHawkish(String title) {
        Map<String, Integer> counts = service.analyzeKeywords(
                List.of(newsOn(LocalDate.of(2026, 6, 18), title)));

        assertThat(counts.get("연준 긴축·금리 인상")).isEqualTo(1);  // 표기가 겹쳐도 기사당 1회
        assertThat(counts.get("연준 완화·금리 인하")).isZero();
        assertThat(service.computePressureIndex(counts)).isPositive();
    }

    @ParameterizedTest
    @ValueSource(strings = {"美 연준, 금리 인하 시사", "한은 금리인하 전망", "기준금리 인하 단행", "기준금리인하 단행"})
    void keywordFallback_rateCutSpellings_countAsDovish(String title) {
        Map<String, Integer> counts = service.analyzeKeywords(
                List.of(newsOn(LocalDate.of(2026, 6, 18), title)));

        assertThat(counts.get("연준 완화·금리 인하")).isEqualTo(1);
        assertThat(counts.get("연준 긴축·금리 인상")).isZero();
        assertThat(service.computePressureIndex(counts)).isNegative();
    }

    // 건수는 강세 요인(침체 4건)이 많아도 가중 지수는 약세(금리 인하 3건×3.0)면, 요약도 지수와 같은 방향이어야 한다
    @Test
    void summary_followsWeightedPressureIndex_notRawCounts() {
        Map<String, Integer> keywords = service.analyzeKeywords(List.of(
                classified("경기침체 우려"), classified("경기침체 우려"),
                classified("경기침체 우려"), classified("경기침체 우려"),
                classified("연준 완화·금리 인하"), classified("연준 완화·금리 인하"),
                classified("연준 완화·금리 인하")));

        assertThat(service.computePressureIndex(keywords)).isEqualTo(-20);
        assertThat(service.generateSummary(keywords, null, null))
                .contains("'경기침체 우려' 관련 기사가 가장 많습니다")
                .contains("달러 약세(원화 강세) 요인이 우세합니다");
    }

    // 지수 배지가 '중립 / 혼조'인 ±10 구간에서는 요약도 한쪽 우세로 단정하지 않는다
    @Test
    void summary_neutralBand_isMixed() {
        Map<String, Integer> keywords = Map.of("연준 긴축·금리 인상", 11, "연준 완화·금리 인하", 9);

        assertThat(service.computePressureIndex(keywords)).isEqualTo(10);
        assertThat(service.generateSummary(keywords, null, null)).contains("방향성이 혼재되어 있습니다");
    }

    @Test
    void summary_strongerThanNeutralBand_isDollarStrength() {
        Map<String, Integer> keywords = Map.of("연준 긴축·금리 인상", 5, "연준 완화·금리 인하", 4);

        assertThat(service.computePressureIndex(keywords)).isEqualTo(11);
        assertThat(service.generateSummary(keywords, null, null)).contains("달러 강세(원화 약세) 요인이 우세합니다");
    }

    // 원인 키워드가 하나도 없으면 자리표시자("분석 중")를 최다 카테고리처럼 말하지 않는다
    @Test
    void summary_withoutCausalKeywords_saysNoneFound() {
        Map<String, Integer> onlyResult = service.analyzeKeywords(List.of(classified("달러 강세")));

        for (Map<String, Integer> keywords : List.of(service.analyzeKeywords(List.of()), onlyResult)) {
            assertThat(service.generateSummary(keywords, null, null))
                    .isEqualTo("최근 뉴스에서 환율 변동 원인으로 볼 만한 키워드를 찾지 못했습니다.");
        }
    }

    private NaverNewsItem classified(String category) {
        NaverNewsItem item = newsOn(LocalDate.of(2026, 6, 18), "제목");
        item.setCategories(Set.of(category));
        return item;
    }
}
