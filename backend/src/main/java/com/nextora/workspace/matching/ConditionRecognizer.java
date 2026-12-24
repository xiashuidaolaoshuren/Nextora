package com.nextora.workspace.matching;

import com.nextora.workspace.job.JobConditionParser;
import com.nextora.workspace.job.SourceQuoteVerifier;
import com.nextora.workspace.job.JobDtos.ExperienceCapView;
import com.nextora.workspace.job.JobDtos.GraduationConditionView;
import com.nextora.workspace.job.JobDtos.LanguageRequirementView;
import com.nextora.workspace.job.JobDtos.WorkRightsRestrictionView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ConditionRecognizer {

    record RecognitionResult(boolean admitted, String quoteStatus, String reasonCode) {}

    private static final List<String> OPTIONAL_MARKERS = List.of(
            "welcome", "preferred", "advantage", "plus", "ideal", "bonus", "desirable",
            "歡迎", "優先", "更佳", "理想", "優先考慮");

    private static final List<String> SPONSORSHIP_CONTRADICTION_MARKERS = List.of(
            "sponsorship available", "visa sponsorship provided", "will sponsor", "provide visa sponsorship",
            "提供工作簽證", "可提供簽證", "協助申請簽證");

    private static final Pattern EN_MONTHS_PATTERN = Pattern.compile("(\\d+)\\s*months?");
    private static final Pattern EN_YEARS_PATTERN = Pattern.compile("(\\d+)\\s*years?");
    private static final Pattern ZH_YEARS_PATTERN = Pattern.compile("(\\d+)\\s*年");
    private static final Pattern ZH_MONTHS_PATTERN = Pattern.compile("(\\d+)\\s*個?月");
    private static final Pattern COHORT_YEAR_PATTERN = Pattern.compile("(20\\d{2})");
    private static final Pattern TOTAL_FULL_TIME_PATTERN = Pattern.compile("full[- ]time\\s+(?:work\\s+)?experience");
    private static final Pattern TOTAL_FULL_TIME_ZH_PATTERN = Pattern.compile("全職(?:工作)?經驗");
    private static final Pattern EN_WORD_DURATION_PATTERN = Pattern.compile(
            "\\b(one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve)\\s+(months?|years?)\\b");
    private static final Pattern ZH_WORD_DURATION_PATTERN = Pattern.compile(
            "(一|二|兩|两|三|四|五|六|七|八|九|十)\\s*(個月|个月|月|年)");
    private static final Map<String, Integer> WORD_NUMBERS = Map.ofEntries(
            Map.entry("one", 1),
            Map.entry("two", 2),
            Map.entry("three", 3),
            Map.entry("four", 4),
            Map.entry("five", 5),
            Map.entry("six", 6),
            Map.entry("seven", 7),
            Map.entry("eight", 8),
            Map.entry("nine", 9),
            Map.entry("ten", 10),
            Map.entry("eleven", 11),
            Map.entry("twelve", 12),
            Map.entry("一", 1),
            Map.entry("二", 2),
            Map.entry("兩", 2),
            Map.entry("两", 2),
            Map.entry("三", 3),
            Map.entry("四", 4),
            Map.entry("五", 5),
            Map.entry("六", 6),
            Map.entry("七", 7),
            Map.entry("八", 8),
            Map.entry("九", 9),
            Map.entry("十", 10));

    private ConditionRecognizer() {}

    static RecognitionResult admitWorkRights(WorkRightsRestrictionView cond, String rawText) {
        String quoteStatus = quoteStatus(cond.origin(), cond.quotedSentence(), rawText);
        if (isCandidateOwnedOrigin(cond.origin())) {
            return new RecognitionResult(true, quoteStatus, null);
        }
        if (!"verified".equals(quoteStatus)) {
            return new RecognitionResult(false, quoteStatus, "QUOTE_NOT_VERBATIM");
        }
        String q = cond.quotedSentence();
        if (!SourceQuoteVerifier.verify(rawText, q).verified()) {
            return new RecognitionResult(false, quoteStatus, "QUOTE_NOT_VERBATIM");
        }
        String claim = switch (String.valueOf(cond.kind())) {
            case "permanent_residency" -> "Permanent residency";
            case "work_permission" -> "Work permission";
            case "no_sponsorship_now_or_future" -> "No sponsorship now or in the future";
            default -> "Sponsorship";
        };
        JobConditionParser.Parsed parsed = JobConditionParser.parse("work_rights", claim, q);
        if (!parsed.parsed() || !(parsed.value() instanceof JobConditionParser.WorkRights workRights)) {
            return new RecognitionResult(false, quoteStatus,
                    parsed.reasonCode() == null ? "QUOTE_MISMATCHES_CONDITION" : parsed.reasonCode());
        }
        if (!workRights.kind().equals(cond.kind())) {
            return new RecognitionResult(false, quoteStatus, "QUOTE_MISMATCHES_CONDITION");
        }
        return new RecognitionResult(true, quoteStatus, null);
    }

    static RecognitionResult admitLanguage(LanguageRequirementView cond, String rawText) {
        String quoteStatus = quoteStatus(cond.origin(), cond.quotedSentence(), rawText);
        if (isCandidateOwnedOrigin(cond.origin())) {
            return new RecognitionResult(true, quoteStatus, null);
        }
        if (!"verified".equals(quoteStatus)) {
            return new RecognitionResult(false, quoteStatus, "QUOTE_NOT_VERBATIM");
        }
        String q = cond.quotedSentence();
        String lower = q.toLowerCase(Locale.ROOT);
        if (hasOptionalMarker(q, lower)) {
            return new RecognitionResult(false, quoteStatus, "OPTIONAL_OR_INVITATION_CLAUSE");
        }
        // Reject modality qualifiers in quote
        if (lower.contains("spoken") || lower.contains("written") || lower.contains("oral")
                || q.contains("口語") || q.contains("書面") || q.contains("讀寫")) {
            return new RecognitionResult(false, quoteStatus, "INCOMPARABLE_LANGUAGE_MODALITY");
        }
        // Reject generic "Chinese" / "中文"
        if (lower.contains("chinese") || q.contains("中文")) {
            return new RecognitionResult(false, quoteStatus, "AMBIGUOUS_LANGUAGE");
        }
        String recognizedLang = recognizeLanguage(q, lower);
        String proposedLang = EligibilityRules.canonicalLanguage(cond.language());
        if (recognizedLang == null || !recognizedLang.equals(proposedLang)) {
            return new RecognitionResult(false, quoteStatus, "QUOTE_MISMATCHES_CONDITION");
        }
        String recognizedLevel = recognizeLanguageLevel(q, lower);
        String proposedLevel = cond.level() == null ? null : cond.level().trim().toLowerCase(Locale.ROOT);
        if (recognizedLevel == null || !recognizedLevel.equals(proposedLevel)) {
            return new RecognitionResult(false, quoteStatus, "QUOTE_MISMATCHES_CONDITION");
        }
        return new RecognitionResult(true, quoteStatus, null);
    }

    static RecognitionResult admitGraduation(GraduationConditionView cond, String rawText) {
        String quoteStatus = quoteStatus(cond.origin(), cond.quotedSentence(), rawText);
        if (isCandidateOwnedOrigin(cond.origin())) {
            return new RecognitionResult(true, quoteStatus, null);
        }
        if (!"verified".equals(quoteStatus)) {
            return new RecognitionResult(false, quoteStatus, "QUOTE_NOT_VERBATIM");
        }
        String q = cond.quotedSentence();
        if (!SourceQuoteVerifier.verify(rawText, q).verified()) {
            return new RecognitionResult(false, quoteStatus, "QUOTE_NOT_VERBATIM");
        }
        JobConditionParser.Parsed parsed = JobConditionParser.parse("graduation", "", q);
        if (!parsed.parsed() || !(parsed.value() instanceof JobConditionParser.Graduation graduation)) {
            return new RecognitionResult(false, quoteStatus,
                    parsed.reasonCode() == null ? "QUOTE_MISMATCHES_CONDITION" : parsed.reasonCode());
        }
        if (!Objects.equals(cond.windowKind(), graduation.windowKind())
                || cond.acceptsExpected() != graduation.acceptsExpected()
                || !Objects.equals(cond.degreeLevel(), graduation.degreeLevel())) {
            return new RecognitionResult(false, quoteStatus, "QUOTE_MISMATCHES_CONDITION");
        }
        if ("cohort".equals(graduation.windowKind())) {
            if (!Objects.equals(cond.cohortYear(), graduation.cohortYear())) {
                return new RecognitionResult(false, quoteStatus, "QUOTE_MISMATCHES_CONDITION");
            }
            return new RecognitionResult(true, quoteStatus, null);
        }
        if ("relative".equals(graduation.windowKind())) {
            if (!Objects.equals(cond.relativeMonths(), graduation.relativeMonths())
                    || !Objects.equals(cond.referenceDate(), graduation.referenceDate())
                    || !Objects.equals(cond.referenceEvent(), graduation.referenceEvent())) {
                return new RecognitionResult(false, quoteStatus, "QUOTE_MISMATCHES_CONDITION");
            }
            return new RecognitionResult(true, quoteStatus, null);
        }
        return new RecognitionResult(false, quoteStatus, "UNSUPPORTED_EXTRACTED_WINDOW");
    }

    static RecognitionResult admitExperienceCap(ExperienceCapView cond, String rawText) {
        String quoteStatus = quoteStatus(cond.origin(), cond.quotedSentence(), rawText);
        if (isCandidateOwnedOrigin(cond.origin())) {
            return new RecognitionResult(true, quoteStatus, null);
        }
        if (!"verified".equals(quoteStatus)) {
            return new RecognitionResult(false, quoteStatus, "QUOTE_NOT_VERBATIM");
        }
        if (!"total_full_time".equals(cond.scope())) {
            return new RecognitionResult(false, quoteStatus, "INCOMPARABLE_EXPERIENCE_SCOPE");
        }
        JobConditionParser.Parsed parsed = JobConditionParser.parse(
                "experience_cap", cond.maxMonths() + " months", cond.quotedSentence());
        if (!parsed.parsed() || !(parsed.value() instanceof JobConditionParser.ExperienceCap cap)) {
            return new RecognitionResult(false, quoteStatus,
                    parsed.reasonCode() == null ? "QUOTE_MISMATCHES_CONDITION" : parsed.reasonCode());
        }
        if (cap.maxMonths() != cond.maxMonths() || !"total_full_time".equals(cap.scope())) {
            return new RecognitionResult(false, quoteStatus, "QUOTE_MISMATCHES_CONDITION");
        }
        return new RecognitionResult(true, quoteStatus, null);
    }

    private static boolean isCandidateOwnedOrigin(String origin) {
        return "manual".equals(origin) || "user_edited".equals(origin);
    }

    static String quoteStatus(String origin, String quotedSentence, String rawText) {
        if (quotedSentence == null || quotedSentence.isBlank()) {
            return "not_applicable".equals(origin) ? "not_applicable" : "none";
        }
        if (rawText != null && rawText.contains(quotedSentence)) {
            return "verified";
        }
        return "unverified";
    }

    private static boolean hasOptionalMarker(String q, String lower) {
        for (String marker : OPTIONAL_MARKERS) {
            if (lower.contains(marker) || q.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasContradiction(String q, String lower) {
        if (q.contains("不提供工作簽證") || q.contains("不提供簽證")) {
            return false;
        }
        for (String marker : SPONSORSHIP_CONTRADICTION_MARKERS) {
            if (lower.contains(marker) || q.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    private static String recognizeWorkRightsKind(String q, String lower) {
        if (lower.contains("hong kong permanent resident required")
                || lower.contains("hong kong permanent residents only")
                || lower.contains("must be a hong kong permanent resident")
                || q.contains("必須為香港永久性居民")
                || q.contains("只限香港永久性居民")) {
            return "permanent_residency";
        }
        if (lower.contains("legally permitted to work") || lower.contains("eligible to work")
                || lower.contains("right to work") || q.contains("合法工作資格") || q.contains("合法工作權利")) {
            return "work_permission";
        }
        if (lower.contains("no sponsorship now or in the future") || q.contains("現時及將來均不提供簽證")) {
            return "no_sponsorship_now_or_future";
        }
        if (lower.contains("no visa sponsorship") || lower.contains("without sponsorship")
                || lower.contains("not sponsor") || q.contains("不提供工作簽證") || q.contains("不提供簽證")) {
            return "sponsorship_to_start";
        }
        return null;
    }

    private static String recognizeLanguage(String q, String lower) {
        if (lower.contains("english") || q.contains("英語") || q.contains("英文")) {
            return "english";
        }
        if (lower.contains("cantonese") || q.contains("廣東話") || q.contains("粵語")) {
            return "cantonese";
        }
        if (lower.contains("mandarin") || lower.contains("putonghua") || q.contains("普通話") || q.contains("國語")) {
            return "mandarin";
        }
        return null;
    }

    private static String recognizeLanguageLevel(String q, String lower) {
        if (lower.contains("fluent") || lower.contains("native") || q.contains("流利") || q.contains("母語")) {
            return "fluent";
        }
        if (lower.contains("proficient") || q.contains("熟練")) {
            return "proficient";
        }
        if (lower.contains("conversational") || q.contains("日常會話")) {
            return "conversational";
        }
        if (lower.contains("basic") || q.contains("基本")) {
            return "basic";
        }
        return null;
    }

    private static Integer extractMonths(String q, String lower) {
        List<Integer> found = new ArrayList<>();
        collectNumbers(EN_MONTHS_PATTERN, lower, 1, found);
        collectNumbers(EN_YEARS_PATTERN, lower, 12, found);
        collectNumbers(ZH_MONTHS_PATTERN, q, 1, found);
        collectNumbers(ZH_YEARS_PATTERN, q, 12, found);
        collectWordDurations(EN_WORD_DURATION_PATTERN, lower, found);
        collectWordDurations(ZH_WORD_DURATION_PATTERN, q, found);

        List<Integer> distinct = found.stream().distinct().toList();
        if (distinct.size() != 1) {
            return null;
        }
        int months = distinct.getFirst();
        return months > 0 && months <= 1200 ? months : null;
    }

    private static void collectNumbers(Pattern pattern, String text, int multiplier, List<Integer> found) {
        Matcher m = pattern.matcher(text);
        while (m.find()) {
            found.add(Integer.parseInt(m.group(1)) * multiplier);
        }
    }

    private static void collectWordDurations(Pattern pattern, String text, List<Integer> found) {
        Matcher m = pattern.matcher(text);
        while (m.find()) {
            Integer number = WORD_NUMBERS.get(m.group(1));
            if (number != null) {
                String unit = m.group(2);
                boolean isMonth = unit.startsWith("month") || unit.endsWith("月");
                found.add(number * (isMonth ? 1 : 12));
            }
        }
    }
}
