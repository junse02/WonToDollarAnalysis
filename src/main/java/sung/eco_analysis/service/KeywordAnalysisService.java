package sung.eco_analysis.service;

import org.springframework.stereotype.Service;
import sung.eco_analysis.dto.AnalysisSummary;
import sung.eco_analysis.dto.NaverNewsItem;
import sung.eco_analysis.dto.RateChangeEvent;
import sung.eco_analysis.entity.RateHistory;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class KeywordAnalysisService {

    private static final Map<String, List<String>> KEYWORD_CATEGORIES = new LinkedHashMap<>();

    static {
        KEYWORD_CATEGORIES.put("연준 긴축·금리 인상", Arrays.asList(
                "금리인상", "금리 인상", "연준 긴축", "Fed 긴축", "FOMC 긴축", "금리 동결", "hawkish", "긴축"
        ));
        KEYWORD_CATEGORIES.put("연준 완화·금리 인하", Arrays.asList(
                "금리인하", "금리 인하", "연준 완화", "Fed 완화", "FOMC 완화", "dovish", "양적완화", "피벗"
        ));
        KEYWORD_CATEGORIES.put("인플레이션·물가", Arrays.asList(
                "인플레이션", "물가상승", "물가 급등", "CPI", "PCE", "인플레", "소비자물가"
        ));
        KEYWORD_CATEGORIES.put("무역·수출 호조", Arrays.asList(
                "수출 증가", "무역흑자", "경상수지 흑자", "수출 호조", "경상흑자"
        ));
        KEYWORD_CATEGORIES.put("무역·수입 압박", Arrays.asList(
                "무역적자", "수입 증가", "경상수지 적자", "수출 감소", "경상적자"
        ));
        KEYWORD_CATEGORIES.put("달러 강세", Arrays.asList(
                "달러 강세", "강달러", "달러 급등", "달러화 강세", "달러 상승"
        ));
        KEYWORD_CATEGORIES.put("달러 약세", Arrays.asList(
                "달러 약세", "약달러", "달러 하락", "달러화 약세", "달러 급락"
        ));
        KEYWORD_CATEGORIES.put("경기침체 우려", Arrays.asList(
                "경기침체", "침체 우려", "경기 둔화", "불황", "성장 둔화", "경기 위축"
        ));
        KEYWORD_CATEGORIES.put("지정학 리스크", Arrays.asList(
                "북한", "지정학", "전쟁", "분쟁", "긴장", "위기", "안보"
        ));
        KEYWORD_CATEGORIES.put("외국인 자금 유입", Arrays.asList(
                "외국인 매수", "외국인 순매수", "외자 유입", "자금 유입", "외국인 투자"
        ));
    }

    // 달러 강세 '원인' 요인 카테고리.
    // "달러 강세/약세" 자체는 환율 변동의 원인이 아니라 결과(시세 언급)이고,
    // 검색어("달러 환율")상 항상 빈번하게 등장해 지수를 왜곡하므로 원인 집합에서 제외한다.
    private static final Set<String> RATE_UP_FACTORS = new HashSet<>(Arrays.asList(
            "연준 긴축·금리 인상", "지정학 리스크", "경기침체 우려", "무역·수입 압박"
    ));
    // 달러 약세 '원인' 요인 카테고리
    private static final Set<String> RATE_DOWN_FACTORS = new HashSet<>(Arrays.asList(
            "연준 완화·금리 인하", "무역·수출 호조", "외국인 자금 유입"
    ));

    // 카테고리별 시장 영향 가중치 (금리 > 지정학/무역 > 수급/기타)
    private static final Map<String, Double> FACTOR_WEIGHTS = new HashMap<>();
    static {
        FACTOR_WEIGHTS.put("연준 긴축·금리 인상", 3.0);
        FACTOR_WEIGHTS.put("연준 완화·금리 인하", 3.0);
        FACTOR_WEIGHTS.put("지정학 리스크", 2.0);
        FACTOR_WEIGHTS.put("무역·수출 호조", 2.0);
        FACTOR_WEIGHTS.put("무역·수입 압박", 1.5);
        FACTOR_WEIGHTS.put("경기침체 우려", 1.5);
        FACTOR_WEIGHTS.put("외국인 자금 유입", 1.5);
    }

    public Map<String, Integer> analyzeKeywords(List<NaverNewsItem> newsItems) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        KEYWORD_CATEGORIES.keySet().forEach(k -> counts.put(k, 0));

        for (NaverNewsItem item : newsItems) {
            for (String category : matchedCategories(item)) {
                counts.merge(category, 1, Integer::sum);
            }
        }
        return sortByValueDesc(counts);
    }

    /** 분류 대상 카테고리 키 목록 (LLM 분류 프롬프트에서 허용 라벨로 사용). */
    public List<String> categoryNames() {
        return new ArrayList<>(KEYWORD_CATEGORIES.keySet());
    }

    // 기사 1건이 매칭되는 카테고리 집합 (카테고리당 최대 1회).
    // LLM 분류 결과(item.categories)가 있으면 그것을 신뢰하고, 없으면 키워드 부분문자열 매칭으로 폴백한다.
    private Set<String> matchedCategories(NaverNewsItem item) {
        Set<String> classified = item.getCategories();
        if (classified != null) {
            // 분류 완료(빈 집합 포함) → 키워드 매칭의 부정문 오탐 없이 LLM 판단 사용
            return classified;
        }
        String text = stripFalsePositives(
                (item.getCleanTitle() + " " + item.getCleanDescription()).toLowerCase());
        Set<String> matched = new LinkedHashSet<>();
        for (Map.Entry<String, List<String>> entry : KEYWORD_CATEGORIES.entrySet()) {
            for (String keyword : entry.getValue()) {
                if (text.contains(keyword.toLowerCase())) {
                    matched.add(entry.getKey());
                    break;
                }
            }
        }
        return matched;
    }

    // 키워드를 부분문자열로 품고 있지만 뜻이 다른 단어. 매칭 전에 지워 오탐을 막는다.
    // 예: "시장 분위기"의 "분위기"가 지정학 리스크 키워드 "위기"에 걸려 달러 강세 요인으로 집계되던 문제.
    private static final List<String> FALSE_POSITIVE_WORDS = List.of("분위기");

    // "외국인 투자자(들이)"·"외국인 투자자금"은 주체를 가리킬 뿐인데 키워드 "외국인 투자"에 걸려,
    // 순매도·이탈 기사까지 '외국인 자금 유입'(달러 약세 요인)으로 집계되던 문제.
    // 지우지 않고 "외국인"·"외국인 자금"으로 줄여 "외국인 투자자들이 순매수"는 "외국인 순매수"로 계속 잡는다.
    private static final Pattern FOREIGN_INVESTOR_FUNDS = Pattern.compile("외국인 투자자금");
    private static final Pattern FOREIGN_INVESTOR = Pattern.compile("외국인 투자자(?:들)?(?:이|가|은|는|의)?");

    private static String stripFalsePositives(String text) {
        for (String word : FALSE_POSITIVE_WORDS) {
            text = text.replace(word, " ");
        }
        text = FOREIGN_INVESTOR_FUNDS.matcher(text).replaceAll("외국인 자금");
        return FOREIGN_INVESTOR.matcher(text).replaceAll("외국인");
    }

    // 시세 '결과'를 나타내는 카테고리 (환율 변동의 원인이 아니므로 원인 차트에서 제외)
    public static final Set<String> RESULT_CATEGORIES = Set.of("달러 강세", "달러 약세");

    /** 키워드 빈도 맵에서 '시세 결과' 카테고리를 제외해 원인 카테고리만 남긴다 (정렬 순서 유지). */
    public Map<String, Integer> causalKeywordsOnly(Map<String, Integer> keywords) {
        Map<String, Integer> result = new LinkedHashMap<>();
        keywords.forEach((k, v) -> {
            if (!RESULT_CATEGORIES.contains(k)) result.put(k, v);
        });
        return result;
    }

    public String getTopKeyword(Map<String, Integer> keywords) {
        // 시세 결과("달러 강세/약세")는 제외하고 원인 카테고리 중 최다 항목을 대표로 사용
        return causalKeywordsOnly(keywords).entrySet().stream()
                .filter(e -> e.getValue() > 0)
                .findFirst()
                .map(Map.Entry::getKey)
                .orElse("분석 중");
    }

    public String generateSummary(Map<String, Integer> keywords, Double currentRate, List<?> history) {
        boolean hasCause = causalKeywordsOnly(keywords).values().stream().anyMatch(v -> v > 0);
        if (!hasCause) return "최근 뉴스에서 환율 변동 원인으로 볼 만한 키워드를 찾지 못했습니다.";

        // 단순 건수 합이 아니라 화면에 함께 표시되는 압력 지수(가중치·중립 구간 포함)로 방향을 정한다.
        // 기준이 다르면 지수는 '약세 우위'인데 요약은 '강세 우세'라고 말하는 모순이 생긴다.
        Boolean direction = predictedDirection(computePressureIndex(keywords));
        String trend;
        if (direction == null) trend = "방향성이 혼재되어 있습니다.";
        else if (direction) trend = "달러 강세(원화 약세) 요인이 우세합니다.";
        else trend = "달러 약세(원화 강세) 요인이 우세합니다.";

        return String.format("최근 뉴스 분석 결과, '%s' 관련 기사가 가장 많습니다. %s",
                getTopKeyword(keywords), trend);
    }

    // ── 날짜별 환율 변동 원인 분석 ──────────────────────────────────────────

    public List<RateChangeEvent> analyzeRateChangeEvents(
            List<RateHistory> history, List<NaverNewsItem> allNews) {

        if (history.size() < 2) return Collections.emptyList();

        // 날짜별 대표 환율 (마지막 기록 사용)
        Map<LocalDate, Double> dailyRates = new LinkedHashMap<>();
        history.forEach(h -> dailyRates.put(h.getRecordedAt().toLocalDate(), h.getRate()));

        // 날짜별 뉴스 그룹핑
        Map<LocalDate, List<NaverNewsItem>> newsByDate = groupNewsByDate(allNews);

        List<LocalDate> dates = new ArrayList<>(dailyRates.keySet());

        List<RateChangeEvent> events = new ArrayList<>();
        for (int i = 1; i < dates.size(); i++) {
            LocalDate today = dates.get(i);
            LocalDate yesterday = dates.get(i - 1);
            double currentRate = dailyRates.get(today);
            double prevRate = dailyRates.get(yesterday);

            double changeAmount = currentRate - prevRate;
            double changePercent = (changeAmount / prevRate) * 100;

            // 0.2% 미만 변동은 제외 (노이즈)
            if (Math.abs(changePercent) < 0.2) continue;

            // 해당 날짜 ±1일 뉴스 수집
            List<NaverNewsItem> relatedNews = getNewsAroundDate(newsByDate, today);
            Map<String, Integer> eventKeywords = analyzeKeywords(relatedNews);
            String topKeyword = getTopKeyword(eventKeywords);

            List<String> newsTitles = relatedNews.stream()
                    .limit(3)
                    .map(NaverNewsItem::getCleanTitle)
                    .collect(Collectors.toList());

            String analysis = generateEventAnalysis(changePercent, eventKeywords, relatedNews.isEmpty());

            // 키워드가 예측한 방향과 실제 변동 방향 일치 여부
            Boolean matched = predictMatch(eventKeywords, changeAmount > 0);

            events.add(new RateChangeEvent(
                    today.format(DateTimeFormatter.ofPattern("yyyy년 MM월 dd일")),
                    currentRate,
                    changeAmount,
                    changePercent,
                    changeAmount > 0,
                    newsTitles,
                    topKeyword,
                    analysis,
                    matched
            ));
        }

        // 최근 날짜 우선 정렬 후 상위 10개 (events는 날짜 오름차순으로 생성됨)
        Collections.reverse(events);
        return events.stream().limit(10).collect(Collectors.toList());
    }

    // ── 압력 지수 + 적중률 종합 ─────────────────────────────────────────────

    // 달러 강세 압력 지수: 카테고리 가중 합산으로 -100~+100 산출
    public int computePressureIndex(Map<String, Integer> keywords) {
        Map<String, Double> weighted = new HashMap<>();
        keywords.forEach((k, v) -> weighted.put(k, (double) v));
        return computePressureIndexWeighted(weighted);
    }

    // 변동일 직전 며칠 뉴스까지 지수에 반영할지 (룩어헤드 방지를 위해 '이후' 날짜는 제외)
    private static final int HISTORY_LOOKBACK_DAYS = 2;

    // 대상일과의 거리별 가중치: 당일(=1.0)이 지수를 지배하고 직전일로 갈수록 감쇠.
    // 미래 기사는 0 (그 날의 변동을 '예측'할 때 다음 날 기사를 쓰면 룩어헤드 편향).
    private static double recencyWeight(int daysBefore) {
        switch (daysBefore) {
            case 0: return 1.0;
            case 1: return 0.6;
            case 2: return 0.3;
            default: return 0.0;
        }
    }

    // 부트스트랩용: 뉴스 윈도우 내 '뉴스가 있는 각 날짜'의 달러 강세 압력 지수를 산출. (날짜 오름차순)
    // 대칭 ±1일 윈도우는 인접일끼리 뉴스를 2/3 공유해 매일 같은 지수가 나오는(변별력 0) 문제가 있었다.
    // 대신 [대상일-N .. 대상일] 트레일링 윈도우에 최신일 가중치를 줘, 각 날짜의 '당일 뉴스'가 지수를 지배하게 한다.
    public Map<LocalDate, Integer> computeHistoricalPressureIndex(List<NaverNewsItem> allNews) {
        Map<LocalDate, List<NaverNewsItem>> newsByDate = groupNewsByDate(allNews);
        Map<LocalDate, Integer> result = new TreeMap<>();
        for (LocalDate date : newsByDate.keySet()) {
            Map<String, Double> weighted = new HashMap<>();
            for (int back = 0; back <= HISTORY_LOOKBACK_DAYS; back++) {
                List<NaverNewsItem> dayNews = newsByDate.get(date.minusDays(back));
                if (dayNews == null) continue;
                double w = recencyWeight(back);
                for (NaverNewsItem item : dayNews) {
                    for (String category : matchedCategories(item)) {
                        weighted.merge(category, w, Double::sum);
                    }
                }
            }
            result.put(date, computePressureIndexWeighted(weighted));
        }
        return result;
    }

    // 가중 키워드 빈도(Map<카테고리, 가중합>)로부터 달러 강세 압력 지수(-100~+100)를 산출
    private int computePressureIndexWeighted(Map<String, Double> weightedCounts) {
        double up = 0, down = 0;
        for (String cat : RATE_UP_FACTORS) {
            up += weightedCounts.getOrDefault(cat, 0.0) * FACTOR_WEIGHTS.getOrDefault(cat, 1.0);
        }
        for (String cat : RATE_DOWN_FACTORS) {
            down += weightedCounts.getOrDefault(cat, 0.0) * FACTOR_WEIGHTS.getOrDefault(cat, 1.0);
        }
        double total = up + down;
        return (total == 0) ? 0 : (int) Math.round((up - down) / total * 100);
    }

    // 압력 지수로 방향 예측: true=강세(상승), false=약세(하락), null=중립
    public Boolean predictedDirection(int index) {
        if (index > 10) return true;
        if (index < -10) return false;
        return null;
    }

    // 적중률(matched/evaluated)은 누적 스냅샷에서 계산해 주입받음
    public AnalysisSummary buildAnalysisSummary(
            Map<String, Integer> keywords, int matchedCount, int evaluatedCount) {

        int index = computePressureIndex(keywords);
        int gauge = (index + 100) / 2;  // -100~100 -> 0~100
        String label = pressureLabel(index);
        int accuracy = (evaluatedCount == 0) ? 0 : (int) Math.round((double) matchedCount / evaluatedCount * 100);

        String summaryText;
        if (evaluatedCount == 0) {
            summaryText = String.format(
                    "달러 강세 압력 지수 %+d (%s). 적중률은 일별 스냅샷이 누적되면 산출됩니다.",
                    index, label);
        } else {
            summaryText = String.format(
                    "달러 강세 압력 지수 %+d (%s). 누적 예측 %d일 중 %d일이 실제 환율 방향과 일치했습니다 (적중률 %d%%).",
                    index, label, evaluatedCount, matchedCount, accuracy);
        }

        boolean accuracyAvailable = evaluatedCount > 0;
        return new AnalysisSummary(index, label, gauge, accuracy, matchedCount, evaluatedCount,
                accuracyAvailable, summaryText);
    }

    // 중립 구간(±10 포함)은 predictedDirection 및 화면 배지 색(>10 / <-10)과 같은 경계를 쓴다.
    // 경계가 어긋나면 지수 +10일 때 '중립' 회색 배지에 '강세 우위' 라벨이 붙고 예측도 중립으로 처리된다.
    private String pressureLabel(int index) {
        Boolean direction = predictedDirection(index);
        if (direction == null) return "중립 / 혼조";
        if (direction) {
            return index >= 40 ? "강한 달러 강세 압력 (원화 약세 심화)" : "달러 강세 우위 (원화 약세)";
        }
        return index <= -40 ? "강한 달러 약세 압력 (원화 강세 심화)" : "달러 약세 우위 (원화 강세)";
    }

    // 뉴스에서 가장 우세한 '방향성 있는' 카테고리로 변동 방향 예측 후 실제와 비교
    private Boolean predictMatch(Map<String, Integer> keywords, boolean actualUp) {
        String dirCat = keywords.entrySet().stream()
                .filter(e -> e.getValue() > 0)
                .filter(e -> RATE_UP_FACTORS.contains(e.getKey()) || RATE_DOWN_FACTORS.contains(e.getKey()))
                .findFirst()
                .map(Map.Entry::getKey)
                .orElse(null);
        if (dirCat == null) return null;  // 예측 불가
        boolean predictedUp = RATE_UP_FACTORS.contains(dirCat);
        return predictedUp == actualUp;
    }

    private Map<LocalDate, List<NaverNewsItem>> groupNewsByDate(List<NaverNewsItem> news) {
        Map<LocalDate, List<NaverNewsItem>> map = new HashMap<>();
        for (NaverNewsItem item : news) {
            ZonedDateTime date = item.getParsedDate();
            if (date != null) {
                map.computeIfAbsent(date.toLocalDate(), k -> new ArrayList<>()).add(item);
            }
        }
        return map;
    }

    // 변동 당일 → 전날 → 다음 날 순. 화면에는 앞의 3건만 보이므로, 날짜순으로 모으면
    // 전날 기사만으로 자리가 차서 정작 변동 당일 기사가 표시되지 않는다.
    private static final int[] NEWS_DAY_OFFSETS = {0, -1, 1};

    private List<NaverNewsItem> getNewsAroundDate(
            Map<LocalDate, List<NaverNewsItem>> newsByDate, LocalDate date) {
        List<NaverNewsItem> result = new ArrayList<>();
        for (int offset : NEWS_DAY_OFFSETS) {
            List<NaverNewsItem> dayNews = newsByDate.get(date.plusDays(offset));
            if (dayNews != null) result.addAll(dayNews);
        }
        return result;
    }

    private String generateEventAnalysis(double changePercent, Map<String, Integer> keywords, boolean noNews) {
        if (noNews) {
            return changePercent > 0
                    ? "관련 뉴스를 찾지 못했습니다. 글로벌 달러 강세 흐름이 영향을 준 것으로 보입니다."
                    : "관련 뉴스를 찾지 못했습니다. 글로벌 달러 약세 흐름이 영향을 준 것으로 보입니다.";
        }

        String topCategory = causalKeywordsOnly(keywords).entrySet().stream()
                .filter(e -> e.getValue() > 0)
                .findFirst()
                .map(Map.Entry::getKey)
                .orElse(null);

        if (topCategory == null) {
            return changePercent > 0
                    ? "뚜렷한 단일 원인 없이 달러 강세 흐름이 나타났습니다."
                    : "뚜렷한 단일 원인 없이 달러 약세 흐름이 나타났습니다.";
        }

        boolean directionMatch = (changePercent > 0 && RATE_UP_FACTORS.contains(topCategory))
                || (changePercent < 0 && RATE_DOWN_FACTORS.contains(topCategory));

        String directionStr = changePercent > 0
                ? String.format("달러가 %.2f%% 상승(원화 약세)", changePercent)
                : String.format("달러가 %.2f%% 하락(원화 강세)", Math.abs(changePercent));

        if (directionMatch) {
            return String.format("%s했습니다. '%s' 관련 보도가 주요 원인으로 분석됩니다.", directionStr, topCategory);
        } else {
            return String.format("%s했습니다. '%s' 보도가 있었으나 다른 요인이 복합적으로 작용한 것으로 보입니다.",
                    directionStr, topCategory);
        }
    }

    private Map<String, Integer> sortByValueDesc(Map<String, Integer> map) {
        List<Map.Entry<String, Integer>> entries = new ArrayList<>(map.entrySet());
        entries.sort((a, b) -> b.getValue().compareTo(a.getValue()));
        Map<String, Integer> sorted = new LinkedHashMap<>();
        entries.forEach(e -> sorted.put(e.getKey(), e.getValue()));
        return sorted;
    }
}
