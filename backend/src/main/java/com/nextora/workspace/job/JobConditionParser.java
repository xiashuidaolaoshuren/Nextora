package com.nextora.workspace.job;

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
    private static final List<String> SPONSORSHIP_OFFERED = List.of(
            "sponsorship available", "visa sponsorship provided", "will sponsor", "provide visa sponsorship",
            "提供工作簽證", "可提供簽證", "協助申請簽證");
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
        for (String marker : SPONSORSHIP_OFFERED) {
            if (lower.contains(marker) || q.contains(marker)) return rejected("QUOTE_CONTRADICTS_CONDITION");
        }
        String recognized = null;
        if (hasAny(lower, "hong kong permanent resident required", "hong kong permanent residents only",
                "must be a hong kong permanent resident") || q.contains("必須為香港永久性居民") || q.contains("只限香港永久性居民")) {
            recognized = "permanent_residency";
        } else if (hasAny(lower, "legally permitted to work", "eligible to work", "right to work")
                || q.contains("合法工作資格") || q.contains("合法工作權利")) {
            recognized = "work_permission";
        } else if (lower.contains("no sponsorship now or in the future") || q.contains("現時及將來均不提供簽證")) {
            recognized = "no_sponsorship_now_or_future";
        } else if (hasAny(lower, "no visa sponsorship", "without sponsorship", "not sponsor")
                || q.contains("不提供工作簽證") || q.contains("不提供簽證")) {
            recognized = "sponsorship_to_start";
        }
        if (recognized == null) return rejected("QUOTE_MISMATCHES_CONDITION");
        String claimed = workRightsClaim(claim, claimLower);
        if (claimed != null && !claimed.equals(recognized)) return rejected("QUOTE_MISMATCHES_CONDITION");
        return new Parsed(new WorkRights(recognized), null);
    }

    private static String workRightsClaim(String claim, String lower) {
        if (lower.contains("permanent resid")) return "permanent_residency";
        if (lower.contains("now or in the future")) return "no_sponsorship_now_or_future";
        if (lower.contains("sponsorship")) return "sponsorship_to_start";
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
        Matcher en = Pattern.compile("(?i)(?:(?:only|must be|limited to)\\s+(20\\d{2})\\s+graduates?|(20\\d{2})\\s+graduates?\\s+only)").matcher(q);
        Matcher zh = Pattern.compile("只限(20\\d{2})年畢業生").matcher(q);
        String year = en.find() ? (en.group(1) != null ? en.group(1) : en.group(2))
                : zh.find() ? zh.group(1) : null;
        if (year != null) {
            Matcher claimYear = Pattern.compile("20\\d{2}").matcher(claim == null ? "" : claim);
            if (claimYear.find() && !claimYear.group().equals(year)) return rejected("QUOTE_MISMATCHES_CONDITION");
            return new Parsed(new Graduation(false, "cohort", null, Integer.parseInt(year), null, null, null, null, null), null);
        }
        if (!lower.contains("graduat") && !q.contains("畢業")) return rejected("QUOTE_MISMATCHES_CONDITION");
        if (!lower.contains("within") && !lower.contains("past") && !q.contains("內")) return rejected("QUOTE_MISMATCHES_CONDITION");
        Integer months = extractMonths(q, lower);
        if (months == null) return rejected("QUOTE_MISMATCHES_CONDITION");
        Matcher claimMonths = Pattern.compile("(\\d+)\\s*(months?|years?)", Pattern.CASE_INSENSITIVE).matcher(claim == null ? "" : claim);
        if (claimMonths.find()) {
            long claimed = Long.parseLong(claimMonths.group(1)) * (claimMonths.group(2).toLowerCase(Locale.ROOT).startsWith("year") ? 12 : 1);
            if (claimed != months) return rejected("QUOTE_MISMATCHES_CONDITION");
        }
        boolean acceptsExpected = (lower.contains("expected") && hasAny(lower, "accept", "welcome", "allow"))
                || q.contains("接受應屆") || q.contains("可接受預期");
        return new Parsed(new Graduation(acceptsExpected, "relative", months, null, null, null, null, null, null), null);
    }

    private static Parsed experienceCap(String claim, String claimLower, String q, String lower) {
        if (lower.contains("post-grad") || lower.contains("post graduation") || q.contains("畢業後")) {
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
