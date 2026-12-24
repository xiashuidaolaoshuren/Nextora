package com.nextora.workspace.job;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure allowlisted projection of a source quote into the typed Job condition families. */
public final class JobConditionParser {
    private JobConditionParser() {}

    public record Parsed(Object value, String reasonCode) {
        public boolean parsed() { return value != null && reasonCode == null; }
    }
    public record Language(String language, String level) {}
    public record WorkRights(String kind) {}
    public record Graduation(boolean acceptsExpected, String windowKind, Integer relativeMonths,
                             Integer cohortYear, String dateFrom, String dateTo, String degreeLevel,
                             String referenceDate, String referenceEvent) {}
    public record ExperienceCap(int maxMonths, String scope) {}

    private static final List<String> OPTIONAL = List.of(
            "welcome", "preferred", "advantage", "plus", "ideal", "bonus", "desirable",
            "歡迎", "優先", "更佳", "理想");
    private static final List<String> SPONSORSHIP_OFFERED_EN = List.of(
            "sponsorship available", "visa sponsorship provided", "will sponsor", "provide visa sponsorship",
            "offer visa sponsorship", "offer sponsorship");
    private static final List<String> SPONSORSHIP_OFFERED_ZH = List.of(
            "提供工作簽證", "可提供簽證", "協助申請簽證");
    private static final Pattern PERMANENT_RESIDENCY_EN = Pattern.compile(
            "\\bhong kong permanent residents?\\s+(?:only|required)\\b|"
                    + "\\b(?:must|required to|needs? to)\\s+be\\s+(?:a\\s+)?hong kong permanent residents?\\b|"
                    + "\\b(?:open\\s+)?(?:only|limited|restricted)\\s+(?:to\\s+)?hong kong permanent residents?\\b|"
                    + "\\b(?:must|required to)\\s+be\\s+(?:a\\s+)?permanent residents?\\s+of\\s+hong kong\\b|"
                    + "\\bpermanent residents?\\s+of\\s+hong kong\\s+(?:only|required)\\b");
    private static final Pattern SPONSORSHIP_NEGATED_PREFIX = Pattern.compile(
            "\\b(?:do not|don't|does not|doesn't|will not|won't|cannot|can't|unable to|not able to|not|no|without|never)"
                    + "\\s+(?:currently\\s+|be\\s+able\\s+to\\s+)?$");
    private static final Pattern SPONSORSHIP_REFUSED = Pattern.compile(
            "(?:\\b(?:do not|don't|does not|doesn't|will not|won't|cannot|can't|unable to|not able to)\\s+"
                    + "(?:provide\\s+|offer\\s+)?(?:visa\\s+|work\\s+visa\\s+|employment\\s+visa\\s+)?sponsor)|"
                    + "\\b(?:no|without|not any)\\s+(?:visa\\s+|work\\s+visa\\s+)?sponsorship|"
                    + "\\b(?:visa\\s+|work\\s+visa\\s+|employment\\s+visa\\s+)?sponsorship\\s+(?:is|are|would\\s+be)\\s+"
                    + "(?:not\\s+(?:available|provided|offered|given|possible)|unavailable)\\b|"
                    + "\\b(?:visa\\s+|work\\s+visa\\s+|employment\\s+visa\\s+)?sponsorship\\s+will\\s+not\\s+be\\s+"
                    + "(?:provided|offered|available|given|possible)\\b|"
                    + "\\bnot\\s+(?:a\\s+)?(?:sponsor|sponsoring)\\b");
    private static final Pattern EN_MONTHS = Pattern.compile("(\\d+)\\s*months?");
    private static final Pattern EN_YEARS = Pattern.compile("(\\d+)\\s*years?");
    private static final Pattern ZH_MONTHS = Pattern.compile("(\\d+)\\s*個?月");
    private static final Pattern ZH_YEARS = Pattern.compile("(\\d+)\\s*年");
    private static final Pattern EN_WORD = Pattern.compile(
            "\\b(one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve)\\s+(months?|years?)\\b");
    private static final Pattern ZH_WORD = Pattern.compile("(一|二|兩|两|三|四|五|六|七|八|九|十)\\s*(個月|个月|月|年)");
    private static final Map<String, Integer> NUMBERS = Map.ofEntries(
            Map.entry("one", 1), Map.entry("two", 2), Map.entry("three", 3), Map.entry("four", 4),
            Map.entry("five", 5), Map.entry("six", 6), Map.entry("seven", 7), Map.entry("eight", 8),
            Map.entry("nine", 9), Map.entry("ten", 10), Map.entry("eleven", 11), Map.entry("twelve", 12),
            Map.entry("一", 1), Map.entry("二", 2), Map.entry("兩", 2), Map.entry("两", 2),
            Map.entry("三", 3), Map.entry("四", 4), Map.entry("五", 5), Map.entry("六", 6),
            Map.entry("七", 7), Map.entry("八", 8), Map.entry("九", 9), Map.entry("十", 10));
    private static final Pattern TOTAL_FULL_TIME = Pattern.compile("full[- ]time\\s+(?:work\\s+)?experience");
    private static final Pattern TOTAL_FULL_TIME_ZH = Pattern.compile("全職(?:工作)?經驗");

    public static Parsed parse(String family, String claim, String quote) {
        if (family == null || quote == null || quote.isBlank()) return rejected("QUOTE_MISSING");
        String q = quote;
        String lower = q.toLowerCase(Locale.ROOT);
        if (hasOptional(q, lower)) return rejected("OPTIONAL_OR_INVITATION_CLAUSE");
        String claimText = claim == null ? "" : claim;
        String claimLower = claimText.toLowerCase(Locale.ROOT);
        return switch (family) {
            case "work_rights" -> workRights(claimText, claimLower, q, lower);
            case "language" -> language(claimText, claimLower, q, lower);
            case "graduation" -> graduation(claimText, claimLower, q, lower);
            case "experience_cap" -> experienceCap(claimText, claimLower, q, lower);
            default -> rejected("UNSUPPORTED_CONDITION");
        };
    }

    private static Parsed workRights(String claim, String claimLower, String q, String lower) {
        if (offersSponsorship(q, lower)) return rejected("QUOTE_CONTRADICTS_CONDITION");
        boolean refused = refusesSponsorship(q, lower);
        String recognized = null;
        if (requiresPermanentResidency(q, lower)) {
            recognized = "permanent_residency";
        } else if (requiresWorkPermission(q, lower)) {
            recognized = "work_permission";
        } else if (refused) {
            boolean future = hasAny(lower, "future", "later on") || hasAny(q, "將來", "未来", "未來");
            boolean present = hasAny(lower, "now", "present", "current", "at this time")
                    || hasAny(q, "現時", "現今", "目前", "現在", "现在");
            if (future && present) {
                recognized = "no_sponsorship_now_or_future";
            } else if (!future) {
                recognized = "sponsorship_to_start";
            }
        }
        if (recognized == null) return rejected("QUOTE_MISMATCHES_CONDITION");
        String claimed = workRightsClaim(claim, claimLower);
        if (claimed != null && !claimed.equals(recognized)) return rejected("QUOTE_MISMATCHES_CONDITION");
        return new Parsed(new WorkRights(recognized), null);
    }

    private static boolean requiresPermanentResidency(String q, String lower) {
        if (hasAny(lower, "need not", "needs not", "do not need", "does not need", "don't need", "doesn't need",
                "not required", "not necessary", "non-permanent", "without permanent",
                "not only", "not limited", "not restricted", "not open")
                || hasAny(q, "毋須", "毋须", "無須", "无须", "无需", "不必", "非香港永久", "不須為", "不需要")) {
            return false;
        }
        if (PERMANENT_RESIDENCY_EN.matcher(lower).find()) return true;
        return hasAny(q, "必須為香港永久性居民", "须为香港永久性居民", "必须为香港永久性居民",
                "須為香港永久性居民", "只限香港永久性居民", "僅限香港永久性居民", "仅限香港永久性居民");
    }

    private static boolean offersSponsorship(String q, String lower) {
        String normalized = lower.replace('\u2019', '\'');
        for (String marker : SPONSORSHIP_OFFERED_EN) {
            int at = normalized.indexOf(marker);
            while (at >= 0) {
                if (!SPONSORSHIP_NEGATED_PREFIX.matcher(normalized.substring(0, at)).find()) return true;
                at = normalized.indexOf(marker, at + 1);
            }
        }
        for (String marker : SPONSORSHIP_OFFERED_ZH) {
            int at = q.indexOf(marker);
            while (at >= 0) {
                if (at == 0 || "不無没沒未".indexOf(q.charAt(at - 1)) < 0) return true;
                at = q.indexOf(marker, at + 1);
            }
        }
        return false;
    }

    private static boolean refusesSponsorship(String q, String lower) {
        if (SPONSORSHIP_REFUSED.matcher(lower.replace('\u2019', '\'')).find()) return true;
        return q.contains("不提供工作簽證") || q.contains("不提供簽證")
                || q.contains("不提供工作签证") || q.contains("不提供签证")
                || q.contains("無簽證贊助") || q.contains("无签证赞助")
                || q.contains("現時及將來均不提供簽證")
                || q.contains("现在和将来都不提供签证");
    }

    private static boolean requiresWorkPermission(String q, String lower) {
        if (hasAny(lower, "without", "no right", "not legally", "not eligible", "not permitted", "not authorized",
                "not authorised", "cannot work", "do not have the right", "doesn't have the right")) {
            return false;
        }
        boolean english = Pattern.compile(
                "\\b(?:must|requires?|required to|needs? to)\\s+(?:be\\s+)?(?:legally\\s+)?(?:permitted|eligible|authori[sz]ed)\\s+to\\s+work\\b|"
                        + "\\b(?:must|requires?|required to|needs? to)\\s+(?:have|hold)\\s+(?:the\\s+|a\\s+)?(?:legal\\s+)?(?:right\\s+to\\s+work|work\\s+permission)\\b")
                .matcher(lower).find();
        boolean chinese = (q.contains("須持有") || q.contains("必须持有") || q.contains("必須持有")
                || q.contains("須有") || q.contains("必须有") || q.contains("必須有"))
                && (q.contains("合法工作資格") || q.contains("合法工作资格")
                || q.contains("合法工作權利") || q.contains("合法工作权利"));
        return english || chinese;
    }

    private static String workRightsClaim(String claim, String lower) {
        if (lower.contains("permanent resid")) return "permanent_residency";
        if (lower.contains("now or in the future")) return "no_sponsorship_now_or_future";
        if (lower.contains("sponsorship")) {
            boolean future = hasAny(lower, "future", "later", "將來", "未來", "未来");
            boolean present = hasAny(lower, "now", "present", "current", "現時", "目前", "現在", "现在");
            if (future && present) return "no_sponsorship_now_or_future";
            return "sponsorship_to_start";
        }
        if (lower.contains("work permission") || lower.contains("legally permitted") || lower.contains("right to work")) return "work_permission";
        return null;
    }

    private static Parsed language(String claim, String claimLower, String q, String lower) {
        if (lower.contains("spoken") || lower.contains("written") || lower.contains("oral") || lower.contains("reading") || lower.contains("writing")
                || hasAny(q, "口語", "書面", "讀寫", "說話")) {
            return rejected("INCOMPARABLE_LANGUAGE_MODALITY");
        }
        if (lower.contains("chinese") || q.contains("中文") || q.contains("華語") || q.contains("漢語")) {
            return rejected("AMBIGUOUS_LANGUAGE");
        }
        Set<String> languages = new LinkedHashSet<>();
        if (lower.contains("english") || q.contains("英語") || q.contains("英文")) languages.add("english");
        if (lower.contains("cantonese") || q.contains("廣東話") || q.contains("粵語") || q.contains("粤语")) languages.add("cantonese");
        if (lower.contains("mandarin") || lower.contains("putonghua") || q.contains("普通話") || q.contains("國語") || q.contains("普通话")) languages.add("mandarin");
        if (languages.size() != 1) return rejected(languages.isEmpty() ? "QUOTE_MISMATCHES_CONDITION" : "AMBIGUOUS_LANGUAGE");
        String lang = languages.iterator().next();
        String level = languageLevel(q, lower);
        if (level == null) return rejected("LANGUAGE_LEVEL_UNSPECIFIED");
        String claimedLang = claimLanguage(claimLower, claim);
        if (claimedLang != null && !claimedLang.equals(lang)) return rejected("QUOTE_MISMATCHES_CONDITION");
        String claimedLevel = languageLevel(claim, claimLower);
        if (claimedLevel != null && !claimedLevel.equals(level)) return rejected("QUOTE_MISMATCHES_CONDITION");
        return new Parsed(new Language(lang, level), null);
    }

    private static String claimLanguage(String lower, String claim) {
        Set<String> found = new LinkedHashSet<>();
        if (lower.contains("english") || claim.contains("英語") || claim.contains("英文")) found.add("english");
        if (lower.contains("cantonese") || claim.contains("廣東話") || claim.contains("粵語")) found.add("cantonese");
        if (lower.contains("mandarin") || lower.contains("putonghua") || claim.contains("普通話") || claim.contains("國語")) found.add("mandarin");
        return found.size() == 1 ? found.iterator().next() : null;
    }

    private static String languageLevel(String text, String lower) {
        if (lower.contains("fluent") || lower.contains("native") || text.contains("流利") || text.contains("母語")) return "fluent";
        if (lower.contains("proficient") || text.contains("熟練") || text.contains("熟练")) return "proficient";
        if (lower.contains("conversational") || text.contains("日常會話")) return "conversational";
        if (lower.contains("basic") || text.contains("基本")) return "basic";
        return null;
    }

    private static Parsed graduation(String claim, String claimLower, String q, String lower) {
        String degree = explicitDegreeLevel(q, lower);
        if (degree == AMBIGUOUS_DEGREE) return rejected("QUOTE_MISMATCHES_CONDITION");
        boolean acceptsExpected = (lower.contains("expected") && hasAny(lower, "accept", "welcome", "allow"))
                || q.contains("接受應屆") || q.contains("可接受預期");
        Matcher en = Pattern.compile("(?i)(?:(?:only|must be|limited to)\\s+(20\\d{2})\\s+graduates?|(20\\d{2})\\s+graduates?\\s+only)").matcher(q);
        Matcher zh = Pattern.compile("只限(20\\d{2})年畢業生").matcher(q);
        String year = en.find() ? (en.group(1) != null ? en.group(1) : en.group(2))
                : zh.find() ? zh.group(1) : null;
        if (year != null) {
            Matcher claimYear = Pattern.compile("20\\d{2}").matcher(claim == null ? "" : claim);
            if (claimYear.find() && !claimYear.group().equals(year)) return rejected("QUOTE_MISMATCHES_CONDITION");
            return new Parsed(new Graduation(false, "cohort", null, Integer.parseInt(year), null, null, degree, null, null), null);
        }
        ExplicitDate dated = explicitDate(q);
        if (dated.ambiguous()) return rejected("QUOTE_MISMATCHES_CONDITION");
        String durationText = dated.withoutDates();
        String durationLower = durationText.toLowerCase(Locale.ROOT);
        if (!durationLower.contains("graduat") && !durationText.contains("畢業")) return rejected("QUOTE_MISMATCHES_CONDITION");
        if (!durationLower.contains("within") && !durationLower.contains("past") && !durationText.contains("內")) {
            return rejected("QUOTE_MISMATCHES_CONDITION");
        }
        Integer months = extractMonths(durationText, durationLower);
        if (months == null) return rejected("QUOTE_MISMATCHES_CONDITION");
        Matcher claimMonths = Pattern.compile("(\\d+)\\s*(months?|years?)", Pattern.CASE_INSENSITIVE).matcher(claim == null ? "" : claim);
        if (claimMonths.find()) {
            long claimed = Long.parseLong(claimMonths.group(1)) * (claimMonths.group(2).toLowerCase(Locale.ROOT).startsWith("year") ? 12 : 1);
            if (claimed != months) return rejected("QUOTE_MISMATCHES_CONDITION");
        }
        String referenceDate = null;
        String referenceEvent = null;
        if (dated.date() != null) {
            referenceDate = dated.date().toString();
        } else if (hasAny(lower, "application deadline", "apply by") || hasAny(q, "申請截止", "截止日期")) {
            referenceEvent = "application_deadline";
        } else if (hasAny(lower, "start date", "commencement", "first day", "joining date")
                || hasAny(q, "入職日", "開始日期")) {
            referenceEvent = "start_date";
        }
        return new Parsed(new Graduation(acceptsExpected, "relative", months, null, null, null,
                degree, referenceDate, referenceEvent), null);
    }

    private static final String AMBIGUOUS_DEGREE = "__ambiguous__";

    private static String explicitDegreeLevel(String q, String lower) {
        Set<String> found = new LinkedHashSet<>();
        if (Pattern.compile("\\b(?:bachelor(?:'s|’s|s)?\\s+(?:degree|graduates?|holders?|students?)|bachelor\\b)").matcher(lower).find()
                || hasAny(q, "學士", "学士")) found.add("bachelor");
        if (Pattern.compile("\\b(?:master(?:'s|’s|s)?\\s+(?:degree\\s+)?(?:graduates?|holders?|students?|degree)|master(?:'s|’s)?\\s+degree)\\b")
                .matcher(lower).find() || hasAny(q, "碩士", "硕士")) found.add("master");
        if (Pattern.compile("\\b(?:doctorate|doctoral|ph\\.?d\\.?|doctor(?:'s|’s)?\\s+degree)\\b").matcher(lower).find()
                || hasAny(q, "博士")) found.add("doctorate");
        if (Pattern.compile("\\b(?:associate(?:'s|’s)?\\s+degree|associate degree)\\b").matcher(lower).find()
                || hasAny(q, "副學士", "副学士")) found.add("associate");
        if (found.size() > 1) return AMBIGUOUS_DEGREE;
        return found.isEmpty() ? null : found.iterator().next();
    }

    private record ExplicitDate(boolean ambiguous, LocalDate date, String withoutDates) {}

    static LocalDate uniqueExplicitDate(String text) {
        ExplicitDate found = explicitDate(text);
        return found.ambiguous() ? null : found.date();
    }

    private static ExplicitDate explicitDate(String q) {
        List<int[]> spans = new ArrayList<>();
        Set<LocalDate> dates = new LinkedHashSet<>();
        Matcher iso = Pattern.compile("(?<!\\d)(\\d{4})-(\\d{2})-(\\d{2})(?!\\d)").matcher(q);
        while (iso.find()) {
            if (!addDate(dates, Integer.parseInt(iso.group(1)), Integer.parseInt(iso.group(2)),
                    Integer.parseInt(iso.group(3)))) return new ExplicitDate(true, null, q);
            spans.add(new int[]{iso.start(), iso.end()});
        }
        Matcher en = Pattern.compile(
                "(?i)\\b(\\d{1,2})(?:st|nd|rd|th)?\\s+(january|february|march|april|may|june|july|august|september|october|november|december|jan|feb|mar|apr|jun|jul|aug|sep|sept|oct|nov|dec)\\.?,?\\s+(\\d{4})\\b")
                .matcher(q);
        while (en.find()) {
            if (!addDate(dates, Integer.parseInt(en.group(3)), monthNumber(en.group(2)), Integer.parseInt(en.group(1)))) {
                return new ExplicitDate(true, null, q);
            }
            spans.add(new int[]{en.start(), en.end()});
        }
        Matcher enMonthFirst = Pattern.compile(
                "(?i)\\b(january|february|march|april|may|june|july|august|september|october|november|december|jan|feb|mar|apr|jun|jul|aug|sep|sept|oct|nov|dec)\\.?\\s+(\\d{1,2})(?:st|nd|rd|th)?,?\\s+(\\d{4})\\b")
                .matcher(q);
        while (enMonthFirst.find()) {
            if (!addDate(dates, Integer.parseInt(enMonthFirst.group(3)), monthNumber(enMonthFirst.group(1)),
                    Integer.parseInt(enMonthFirst.group(2)))) return new ExplicitDate(true, null, q);
            spans.add(new int[]{enMonthFirst.start(), enMonthFirst.end()});
        }
        Matcher zh = Pattern.compile("(\\d{4})\\s*年\\s*(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*[日號号]").matcher(q);
        while (zh.find()) {
            if (!addDate(dates, Integer.parseInt(zh.group(1)), Integer.parseInt(zh.group(2)),
                    Integer.parseInt(zh.group(3)))) return new ExplicitDate(true, null, q);
            spans.add(new int[]{zh.start(), zh.end()});
        }
        if (dates.size() > 1) return new ExplicitDate(true, null, q);
        LocalDate date = dates.isEmpty() ? null : dates.iterator().next();
        List<int[]> ordered = spans.stream().sorted((a, b) -> Integer.compare(b[0], a[0])).toList();
        StringBuilder remaining = new StringBuilder(q);
        for (int[] span : ordered) remaining.delete(span[0], span[1]);
        return new ExplicitDate(false, date, remaining.toString());
    }

    private static boolean addDate(Set<LocalDate> dates, int year, int month, int day) {
        try {
            dates.add(LocalDate.of(year, month, day));
            return true;
        } catch (DateTimeException e) {
            return false;
        }
    }

    private static int monthNumber(String name) {
        String month = name.toLowerCase(Locale.ROOT);
        if (month.startsWith("jan")) return 1;
        if (month.startsWith("feb")) return 2;
        if (month.startsWith("mar")) return 3;
        if (month.startsWith("apr")) return 4;
        if (month.equals("may")) return 5;
        if (month.startsWith("jun")) return 6;
        if (month.startsWith("jul")) return 7;
        if (month.startsWith("aug")) return 8;
        if (month.startsWith("sep")) return 9;
        if (month.startsWith("oct")) return 10;
        if (month.startsWith("nov")) return 11;
        return 12;
    }

    private static Parsed experienceCap(String claim, String claimLower, String q, String lower) {
        if (hasIncomparableExperienceScope(q, lower)) {
            return rejected("INCOMPARABLE_EXPERIENCE_SCOPE");
        }
        boolean total = TOTAL_FULL_TIME.matcher(lower).find() || TOTAL_FULL_TIME_ZH.matcher(q).find();
        boolean cap = lower.contains("no more than") || lower.contains("maximum") || lower.contains("at most")
                || lower.contains("up to") || q.contains("不超過") || q.contains("不得超過") || q.contains("最多");
        if (!total || !cap) return rejected("QUOTE_MISMATCHES_CONDITION");
        Integer months = extractMonths(q, lower);
        if (months == null) return rejected("QUOTE_MISMATCHES_CONDITION");
        Matcher claimed = Pattern.compile("(\\d+)\\s*(months?|years?)", Pattern.CASE_INSENSITIVE).matcher(claim == null ? "" : claim);
        if (claimed.find()) {
            long value = Long.parseLong(claimed.group(1)) * (claimed.group(2).toLowerCase(Locale.ROOT).startsWith("year") ? 12 : 1);
            if (value != months) return rejected("QUOTE_MISMATCHES_CONDITION");
        }
        return new Parsed(new ExperienceCap(months, "total_full_time"), null);
    }

    private static boolean hasIncomparableExperienceScope(String q, String lower) {
        if (hasAny(lower, "post-grad", "post graduation", "postgraduation", "after graduation",
                "after graduating", "since graduation", "since graduating", "upon graduation",
                "following graduation", "from graduation", "before graduation")
                || hasAny(q, "畢業後", "毕业后", "畢業之後", "毕业之后", "自畢業", "自毕业")) {
            return true;
        }
        return Pattern.compile("(?:full[- ]time\\s+)?(?:work\\s+)?experience\\b.{0,24}\\b"
                + "(?:as|in|within|at)\\s+(?:a\\b|an\\b|the\\b|[a-z])").matcher(lower).find();
    }

    private static Integer extractMonths(String q, String lower) {
        List<Integer> found = new ArrayList<>();
        collect(EN_MONTHS, lower, 1, found);
        collect(EN_YEARS, lower, 12, found);
        collect(ZH_MONTHS, q, 1, found);
        collect(ZH_YEARS, q, 12, found);
        Matcher words = EN_WORD.matcher(lower);
        while (words.find()) found.add(NUMBERS.get(words.group(1)) * (words.group(2).startsWith("month") ? 1 : 12));
        Matcher zhWords = ZH_WORD.matcher(q);
        while (zhWords.find()) found.add(NUMBERS.get(zhWords.group(1)) * (zhWords.group(2).endsWith("月") ? 1 : 12));
        List<Integer> distinct = found.stream().distinct().toList();
        if (distinct.size() != 1) return null;
        int months = distinct.getFirst();
        return months > 0 && months <= 1200 ? months : null;
    }

    private static void collect(Pattern pattern, String text, int multiplier, List<Integer> found) {
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            try {
                long value = Long.parseLong(matcher.group(1)) * multiplier;
                if (value <= Integer.MAX_VALUE) found.add((int) value);
                else found.add(-1);
            } catch (NumberFormatException e) {
                found.add(-1);
            }
        }
    }

    private static boolean hasOptional(String q, String lower) {
        for (String marker : OPTIONAL) if (lower.contains(marker) || q.contains(marker)) return true;
        return false;
    }

    private static boolean hasAny(String text, String... markers) {
        for (String marker : markers) if (text.contains(marker)) return true;
        return false;
    }

    private static Parsed rejected(String reason) { return new Parsed(null, reason); }
}
