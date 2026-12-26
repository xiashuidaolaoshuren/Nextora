package com.nextora.workspace.matching;

import com.nextora.workspace.job.JobConditionParser;
import com.nextora.workspace.job.SourceQuoteVerifier;
import com.nextora.workspace.job.JobDtos.ExperienceCapView;
import com.nextora.workspace.job.JobDtos.GraduationConditionView;
import com.nextora.workspace.job.JobDtos.LanguageRequirementView;
import com.nextora.workspace.job.JobDtos.WorkRightsRestrictionView;

import java.util.Locale;
import java.util.Objects;

final class ConditionRecognizer {

    record RecognitionResult(boolean admitted, String quoteStatus, String reasonCode) {}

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
        JobConditionParser.Languages read = JobConditionParser.languages("", cond.quotedSentence());
        String proposedLang = EligibilityRules.canonicalLanguage(cond.language());
        String proposedLevel = cond.level() == null ? null : cond.level().trim().toLowerCase(Locale.ROOT);
        boolean stated = read.languages().stream()
                .anyMatch(item -> item.language().equals(proposedLang) && item.level().equals(proposedLevel));
        if (!stated) {
            return new RecognitionResult(false, quoteStatus,
                    read.languages().isEmpty() ? read.unresolvedReason() : "QUOTE_MISMATCHES_CONDITION");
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
        if ("date_range".equals(graduation.windowKind())) {
            if (!Objects.equals(cond.dateFrom(), graduation.dateFrom())
                    || !Objects.equals(cond.dateTo(), graduation.dateTo())) {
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
}
