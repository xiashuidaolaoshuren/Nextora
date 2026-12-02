package com.nextora.workspace.matching;

import com.nextora.workspace.job.JobDtos.ExperienceCapView;
import com.nextora.workspace.job.JobDtos.GraduationConditionView;
import com.nextora.workspace.job.JobDtos.LanguageRequirementView;
import com.nextora.workspace.job.JobDtos.WorkRightsRestrictionView;

import java.util.List;
import java.util.Locale;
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
        String lower = q.toLowerCase(Locale.ROOT);
        if (hasOptionalMarker(q, lower)) {
            return new RecognitionResult(false, quoteStatus, "OPTIONAL_OR_INVITATION_CLAUSE");
        }
        if (hasContradiction(q, lower)) {
            return new RecognitionResult(false, quoteStatus, "QUOTE_CONTRADICTS_CONDITION");
        }
        String recognizedKind = recognizeWorkRightsKind(q, lower);
        if (recognizedKind == null || !recognizedKind.equals(cond.kind())) {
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
        String lower = q.toLowerCase(Locale.ROOT);
        if (hasOptionalMarker(q, lower)) {
            return new RecognitionResult(false, quoteStatus, "OPTIONAL_OR_INVITATION_CLAUSE");
        }
        if ("cohort".equals(cond.windowKind())) {
            Matcher m = COHORT_YEAR_PATTERN.matcher(q);
            if (!m.find() || cond.cohortYear() == null || Integer.parseInt(m.group(1)) != cond.cohortYear()) {
                return new RecognitionResult(false, quoteStatus, "QUOTE_MISMATCHES_CONDITION");
            }
            if (!lower.contains("graduate") && !q.contains("畢業")) {
                return new RecognitionResult(false, quoteStatus, "QUOTE_MISMATCHES_CONDITION");
            }
            return new RecognitionResult(true, quoteStatus, null);
        }
        if ("relative".equals(cond.windowKind())) {
            Integer months = extractMonths(q, lower);
            if (months == null || cond.relativeMonths() == null || !months.equals(cond.relativeMonths())) {
                return new RecognitionResult(false, quoteStatus, "QUOTE_MISMATCHES_CONDITION");
            }
            if (!lower.contains("graduat") && !q.contains("畢業")) {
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
        String q = cond.quotedSentence();
        String lower = q.toLowerCase(Locale.ROOT);
        if (hasOptionalMarker(q, lower)) {
            return new RecognitionResult(false, quoteStatus, "OPTIONAL_OR_INVITATION_CLAUSE");
        }
        if (lower.contains("post-grad") || lower.contains("post graduation") || q.contains("畢業後")) {
            return new RecognitionResult(false, quoteStatus, "INCOMPARABLE_EXPERIENCE_SCOPE");
        }
        boolean hasTotalFullTime = (lower.contains("full-time") || lower.contains("full time") || q.contains("全職"))
                && (lower.contains("experience") || q.contains("經驗"));
        boolean hasCap = lower.contains("no more than") || lower.contains("maximum") || lower.contains("at most")
                || lower.contains("up to") || q.contains("不超過") || q.contains("最多");
        if (!hasTotalFullTime || !hasCap) {
            return new RecognitionResult(false, quoteStatus, "QUOTE_MISMATCHES_CONDITION");
        }
        Integer months = extractMonths(q, lower);
        if (months == null || months != cond.maxMonths()) {
            return new RecognitionResult(false, quoteStatus, "QUOTE_MISMATCHES_CONDITION");
        }
        if (!"total_full_time".equals(cond.scope())) {
            return new RecognitionResult(false, quoteStatus, "INCOMPARABLE_EXPERIENCE_SCOPE");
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
        if (lower.contains("permanent resident") || q.contains("永久性居民") || q.contains("永久居民")) {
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
        Matcher m = EN_MONTHS_PATTERN.matcher(lower);
        if (m.find()) {
            return Integer.parseInt(m.group(1));
        }
        m = EN_YEARS_PATTERN.matcher(lower);
        if (m.find()) {
            return Integer.parseInt(m.group(1)) * 12;
        }
        m = ZH_MONTHS_PATTERN.matcher(q);
        if (m.find()) {
            return Integer.parseInt(m.group(1));
        }
        m = ZH_YEARS_PATTERN.matcher(q);
        if (m.find()) {
            return Integer.parseInt(m.group(1)) * 12;
        }
        return null;
    }
}
