package com.nextora.workspace.matching;

import com.nextora.workspace.job.JobDtos.ExperienceCapView;
import com.nextora.workspace.job.JobDtos.GraduationConditionView;
import com.nextora.workspace.job.JobDtos.LanguageRequirementView;
import com.nextora.workspace.job.JobDtos.WorkRightsRestrictionView;
import com.nextora.workspace.profile.ProfileDtos.GraduationDateView;
import com.nextora.workspace.profile.ProfileDtos.LanguageAbilityView;
import com.nextora.workspace.profile.ProfileDtos.Profile;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static com.nextora.workspace.matching.MatchDtos.EligibilityCheckView;

final class EligibilityRules {

    private static final Set<String> CURRENT_TIMINGS = Set.of("current", "now", "to_start");
    private static final Map<String, Integer> LANGUAGE_RANK = Map.of(
            "none", 0,
            "basic", 1,
            "conversational", 2,
            "proficient", 3,
            "fluent", 4);
    private static final Map<String, String> LANGUAGE_ALIASES = Map.ofEntries(
            Map.entry("english", "english"),
            Map.entry("eng", "english"),
            Map.entry("en", "english"),
            Map.entry("英文", "english"),
            Map.entry("英語", "english"),
            Map.entry("英语", "english"),
            Map.entry("cantonese", "cantonese"),
            Map.entry("yue", "cantonese"),
            Map.entry("廣東話", "cantonese"),
            Map.entry("粵語", "cantonese"),
            Map.entry("广东话", "cantonese"),
            Map.entry("粤语", "cantonese"),
            Map.entry("mandarin", "mandarin"),
            Map.entry("putonghua", "mandarin"),
            Map.entry("pth", "mandarin"),
            Map.entry("普通話", "mandarin"),
            Map.entry("國語", "mandarin"),
            Map.entry("普通话", "mandarin"),
            Map.entry("国语", "mandarin"));
    private static final Set<String> AMBIGUOUS_CHINESE = Set.of("chinese", "中文", "華語", "华语", "漢語", "汉语");
    private static final List<String> MODALITY_TOKENS = List.of(
            "spoken", "written", "oral", "reading", "writing", "口語", "口语", "書面", "书面", "讀寫", "读写", "說話", "说话");

    private EligibilityRules() {}

    static EligibilityCheckView evaluateWorkRights(
            List<WorkRightsRestrictionView> conditions, String rawText, Profile profile) {
        if (conditions == null || conditions.isEmpty()) {
            return EligibilityCheckView.missingCondition("work_rights");
        }
        EligibilityCheckView bestWorst = null;
        for (WorkRightsRestrictionView cond : conditions) {
            EligibilityCheckView row = evaluateSingleWorkRights(cond, rawText, profile);
            bestWorst = pickWorst(bestWorst, row);
        }
        return bestWorst;
    }

    private static EligibilityCheckView evaluateSingleWorkRights(
            WorkRightsRestrictionView cond, String rawText, Profile profile) {
        ConditionRecognizer.RecognitionResult rec = ConditionRecognizer.admitWorkRights(cond, rawText);
        String quoteStatus = rec.quoteStatus();
        if (!rec.admitted()) {
            return unknownWorkRights(cond, quoteStatus, rec.reasonCode(), null, null, null);
        }
        String timing = cond.timing() == null ? "" : cond.timing().trim().toLowerCase(Locale.ROOT);
        return switch (cond.kind()) {
            case "permanent_residency" -> {
                if (!timing.isEmpty() && !CURRENT_TIMINGS.contains(timing)) {
                    yield unknownWorkRights(cond, quoteStatus, "UNSUPPORTED_CONDITION_TIMING", "hongKongPermanentResident", "permanent_residency", profile.hongKongPermanentResident());
                }
                Boolean pr = profile.hongKongPermanentResident();
                if (pr == null) {
                    yield unknownWorkRights(cond, quoteStatus, "PROFILE_FACT_MISSING", "hongKongPermanentResident", "permanent_residency", null);
                }
                yield pr
                        ? passWorkRights(cond, quoteStatus, "hongKongPermanentResident", "permanent_residency", true)
                        : failWorkRights(cond, quoteStatus, "PERMANENT_RESIDENCY_REQUIRED", "hongKongPermanentResident", "permanent_residency", false);
            }
            case "work_permission" -> {
                if (!timing.isEmpty() && !CURRENT_TIMINGS.contains(timing)) {
                    yield unknownWorkRights(cond, quoteStatus, "UNSUPPORTED_CONDITION_TIMING", "workPermission", "work_permission", profile.workPermission());
                }
                String wp = profile.workPermission();
                if (wp == null) {
                    yield unknownWorkRights(cond, quoteStatus, "PROFILE_FACT_MISSING", "workPermission", "work_permission", null);
                }
                yield switch (wp) {
                    case "yes" -> passWorkRights(cond, quoteStatus, "workPermission", "work_permission", "yes");
                    case "no" -> failWorkRights(cond, quoteStatus, "WORK_PERMISSION_REQUIRED", "workPermission", "work_permission", "no");
                    case "yes_with_restrictions" -> unknownWorkRights(cond, quoteStatus, "RESTRICTED_WORK_PERMISSION_UNESTABLISHED", "workPermission", "work_permission", "yes_with_restrictions");
                    default -> unknownWorkRights(cond, quoteStatus, "PROFILE_FACT_MISSING", "workPermission", "work_permission", wp);
                };
            }
            case "sponsorship_to_start" -> {
                if (!timing.isEmpty() && !CURRENT_TIMINGS.contains(timing)) {
                    yield unknownWorkRights(cond, quoteStatus, "UNSUPPORTED_CONDITION_TIMING", "sponsorshipToStart", "sponsorship_to_start", profile.sponsorshipToStart());
                }
                Boolean sp = profile.sponsorshipToStart();
                if (sp == null) {
                    yield unknownWorkRights(cond, quoteStatus, "PROFILE_FACT_MISSING", "sponsorshipToStart", "sponsorship_to_start", null);
                }
                yield sp
                        ? failWorkRights(cond, quoteStatus, "SPONSORSHIP_TO_START_REQUIRED", "sponsorshipToStart", "sponsorship_to_start", true)
                        : passWorkRights(cond, quoteStatus, "sponsorshipToStart", "sponsorship_to_start", false);
            }
            case "no_sponsorship_now_or_future" -> {
                Boolean sp = profile.sponsorshipToStart();
                if (Boolean.TRUE.equals(sp)) {
                    yield failWorkRights(cond, quoteStatus, "SPONSORSHIP_TO_START_REQUIRED", "sponsorshipToStart", "no_sponsorship_now_or_future", true);
                }
                yield unknownWorkRights(cond, quoteStatus, "FUTURE_SPONSORSHIP_NOT_ASSESSED", "sponsorshipToStart", "no_sponsorship_now_or_future", sp);
            }
            default -> unknownWorkRights(cond, quoteStatus, "UNSUPPORTED_CONDITION", null, cond.kind(), null);
        };
    }

    static EligibilityCheckView pickWorst(EligibilityCheckView current, EligibilityCheckView candidate) {
        if (current == null) {
            return candidate;
        }
        return severity(candidate.status()) > severity(current.status()) ? candidate : current;
    }

    private static int severity(String status) {
        return switch (status) {
            case "fail" -> 2;
            case "unknown" -> 1;
            default -> 0;
        };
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

    static boolean isAssessableOrigin(String origin, String quoteStatus) {
        return "manual".equals(origin) || "user_edited".equals(origin) || "verified".equals(quoteStatus);
    }

    private static EligibilityCheckView passWorkRights(
            WorkRightsRestrictionView cond, String quoteStatus, String profileField, Object jobVal, Object profileVal) {
        return new EligibilityCheckView(
                "work_rights", "pass", "ELIGIBILITY_MET", profileField, cond.id(), cond.origin(), quoteStatus, null, null, null, jobVal, profileVal);
    }

    private static EligibilityCheckView failWorkRights(
            WorkRightsRestrictionView cond, String quoteStatus, String reasonCode, String profileField, Object jobVal, Object profileVal) {
        return new EligibilityCheckView(
                "work_rights", "fail", reasonCode, profileField, cond.id(), cond.origin(), quoteStatus, null, null, null, jobVal, profileVal);
    }

    private static EligibilityCheckView unknownWorkRights(
            WorkRightsRestrictionView cond, String quoteStatus, String reasonCode, String profileField, Object jobVal, Object profileVal) {
        return new EligibilityCheckView(
                "work_rights", "unknown", reasonCode, profileField, cond.id(), cond.origin(), quoteStatus, null, null, null, jobVal, profileVal);
    }

    static EligibilityCheckView evaluateLanguages(
            List<LanguageRequirementView> conditions, String rawText, Profile profile) {
        if (conditions == null || conditions.isEmpty()) {
            return EligibilityCheckView.missingCondition("language");
        }
        EligibilityCheckView worst = null;
        for (LanguageRequirementView cond : conditions) {
            EligibilityCheckView row = evaluateSingleLanguage(cond, rawText, profile);
            worst = pickWorst(worst, row);
        }
        return worst;
    }

    private static EligibilityCheckView evaluateSingleLanguage(
            LanguageRequirementView cond, String rawText, Profile profile) {
        ConditionRecognizer.RecognitionResult rec = ConditionRecognizer.admitLanguage(cond, rawText);
        String quoteStatus = rec.quoteStatus();
        if (!rec.admitted()) {
            return new EligibilityCheckView(
                    "language", "unknown", rec.reasonCode(), "languages", cond.id(), cond.origin(), quoteStatus, null, null, null, null, null);
        }
        String rawLang = cond.language() == null ? "" : cond.language().trim();
        String lowerLang = rawLang.toLowerCase(Locale.ROOT);
        for (String mod : MODALITY_TOKENS) {
            if (lowerLang.contains(mod)) {
                return new EligibilityCheckView(
                        "language", "unknown", "INCOMPARABLE_LANGUAGE_MODALITY", "languages", cond.id(), cond.origin(), quoteStatus, null, null, null, rawLang, null);
            }
        }
        if (AMBIGUOUS_CHINESE.contains(lowerLang)) {
            return new EligibilityCheckView(
                    "language", "unknown", "AMBIGUOUS_LANGUAGE", "languages", cond.id(), cond.origin(), quoteStatus, null, null, null, rawLang, null);
        }
        String canonical = canonicalLanguage(rawLang);
        Integer requiredRank = cond.level() == null ? null : LANGUAGE_RANK.get(cond.level().trim().toLowerCase(Locale.ROOT));
        if (requiredRank == null) {
            return new EligibilityCheckView(
                    "language", "unknown", "LANGUAGE_LEVEL_UNSPECIFIED", "languages", cond.id(), cond.origin(), quoteStatus, null, null, null, Map.of("language", canonical), null);
        }

        String matchedProfileLevel = null;
        if (profile.languages() != null) {
            for (LanguageAbilityView ability : profile.languages()) {
                if (ability.language() == null) {
                    continue;
                }
                String pLower = ability.language().trim().toLowerCase(Locale.ROOT);
                String pCanonical = LANGUAGE_ALIASES.getOrDefault(pLower, pLower);
                if (canonical.equals(pCanonical)) {
                    matchedProfileLevel = ability.level();
                    break;
                }
            }
        }
        if (matchedProfileLevel == null) {
            return new EligibilityCheckView(
                    "language", "unknown", "PROFILE_FACT_MISSING", "languages", cond.id(), cond.origin(), quoteStatus, null, null, null, Map.of("language", canonical, "level", cond.level()), null);
        }
        Integer profileRank = LANGUAGE_RANK.get(matchedProfileLevel.trim().toLowerCase(Locale.ROOT));
        if (profileRank == null) {
            return new EligibilityCheckView(
                    "language", "unknown", "PROFILE_FACT_MISSING", "languages", cond.id(), cond.origin(), quoteStatus, null, null, null, Map.of("language", canonical, "level", cond.level()), matchedProfileLevel);
        }
        Map<String, String> jobVal = Map.of("language", canonical, "level", cond.level());
        Map<String, String> profVal = Map.of("language", canonical, "level", matchedProfileLevel);
        if (profileRank >= requiredRank) {
            return new EligibilityCheckView(
                    "language", "pass", "ELIGIBILITY_MET", "languages", cond.id(), cond.origin(), quoteStatus, null, null, null, jobVal, profVal);
        }
        return new EligibilityCheckView(
                "language", "fail", "LANGUAGE_LEVEL_BELOW_REQUIRED", "languages", cond.id(), cond.origin(), quoteStatus, null, null, null, jobVal, profVal);
    }

    static String canonicalLanguage(String rawLang) {
        if (rawLang == null) {
            return "";
        }
        String lower = rawLang.trim().toLowerCase(Locale.ROOT);
        return LANGUAGE_ALIASES.getOrDefault(lower, lower);
    }

    static EligibilityCheckView evaluateGraduation(
            List<GraduationConditionView> conditions,
            String jobDeadline,
            String rawText,
            Profile profile,
            LocalDate assessmentDate) {
        if (conditions == null || conditions.isEmpty()) {
            return EligibilityCheckView.missingCondition("graduation");
        }
        EligibilityCheckView worst = null;
        for (GraduationConditionView cond : conditions) {
            EligibilityCheckView row = evaluateSingleGraduation(cond, jobDeadline, rawText, profile, assessmentDate);
            worst = pickWorst(worst, row);
        }
        return worst;
    }

    private static EligibilityCheckView evaluateSingleGraduation(
            GraduationConditionView cond,
            String jobDeadline,
            String rawText,
            Profile profile,
            LocalDate assessmentDate) {
        ConditionRecognizer.RecognitionResult rec = ConditionRecognizer.admitGraduation(cond, rawText);
        String quoteStatus = rec.quoteStatus();
        if (!rec.admitted()) {
            return new EligibilityCheckView(
                    "graduation", "unknown", rec.reasonCode(), "graduationDates", cond.id(), cond.origin(), quoteStatus, null, null, null, null, null);
        }
        LocalDate winStart;
        LocalDate winEnd;
        String basis = null;
        LocalDate resolvedRefDate = null;
        String refEvent = cond.referenceEvent();
        switch (cond.windowKind()) {
            case "cohort" -> {
                if (cond.cohortYear() == null) {
                    return new EligibilityCheckView(
                            "graduation", "unknown", "JOB_CONDITION_INCOMPLETE", "graduationDates", cond.id(), cond.origin(), quoteStatus, null, null, null, null, null);
                }
                winStart = LocalDate.of(cond.cohortYear(), 1, 1);
                winEnd = LocalDate.of(cond.cohortYear(), 12, 31);
            }
            case "date_range" -> {
                winStart = cond.dateFrom() != null ? LocalDate.parse(cond.dateFrom()) : LocalDate.MIN;
                winEnd = cond.dateTo() != null ? LocalDate.parse(cond.dateTo()) : LocalDate.MAX;
            }
            case "relative" -> {
                if (cond.relativeMonths() == null) {
                    return new EligibilityCheckView(
                            "graduation", "unknown", "JOB_CONDITION_INCOMPLETE", "graduationDates", cond.id(), cond.origin(), quoteStatus, null, null, refEvent, null, null);
                }
                if (cond.referenceDate() != null) {
                    resolvedRefDate = LocalDate.parse(cond.referenceDate());
                    basis = "job_date";
                } else if (refEvent != null && !refEvent.isBlank()) {
                    if ("application_deadline".equals(refEvent) && jobDeadline != null && !jobDeadline.isBlank()) {
                        resolvedRefDate = LocalDate.parse(jobDeadline);
                        basis = "job_event";
                    } else {
                        return new EligibilityCheckView(
                                "graduation", "unknown", "GRADUATION_REFERENCE_UNRESOLVED", "graduationDates", cond.id(), cond.origin(), quoteStatus, "unresolved_event", null, refEvent, null, null);
                    }
                } else {
                    resolvedRefDate = assessmentDate;
                    basis = "assessment_date";
                }
                winStart = resolvedRefDate.minusMonths(cond.relativeMonths());
                winEnd = resolvedRefDate;
            }
            default -> {
                return new EligibilityCheckView(
                        "graduation", "unknown", "UNSUPPORTED_CONDITION", "graduationDates", cond.id(), cond.origin(), quoteStatus, null, null, null, null, null);
            }
        }

        List<GraduationDateView> allInScope = (profile.graduationDates() == null ? List.<GraduationDateView>of() : profile.graduationDates())
                .stream()
                .filter(g -> cond.degreeLevel() == null || cond.degreeLevel().equals(g.degreeLevel()))
                .toList();
        List<GraduationDateView> scopedCompleted = allInScope.stream()
                .filter(g -> "completed".equals(g.status()))
                .toList();
        List<GraduationDateView> scopedExpected = allInScope.stream()
                .filter(g -> "expected".equals(g.status()))
                .toList();

        if (!scopedCompleted.isEmpty()) {
            IntervalOutcome completedOutcome = classifyInterval(scopedCompleted, winStart, winEnd);
            if ("pass".equals(completedOutcome.status())) {
                return new EligibilityCheckView(
                        "graduation", "pass", "ELIGIBILITY_MET", "graduationDates", cond.id(), cond.origin(), quoteStatus, basis, resolvedRefDate, refEvent, cond.windowKind(), completedOutcome.sample());
            }
            if (cond.acceptsExpected() && !scopedExpected.isEmpty()) {
                IntervalOutcome expectedOutcome = classifyInterval(scopedExpected, winStart, winEnd);
                if ("pass".equals(expectedOutcome.status())) {
                    return new EligibilityCheckView(
                            "graduation", "pass", "ELIGIBILITY_MET", "graduationDates", cond.id(), cond.origin(), quoteStatus, basis, resolvedRefDate, refEvent, cond.windowKind(), expectedOutcome.sample());
                }
                if ("unknown".equals(expectedOutcome.status())) {
                    return new EligibilityCheckView(
                            "graduation", "unknown", expectedOutcome.reasonCode(), "graduationDates", cond.id(), cond.origin(), quoteStatus, basis, resolvedRefDate, refEvent, cond.windowKind(), expectedOutcome.sample());
                }
            }
            return new EligibilityCheckView(
                    "graduation", completedOutcome.status(), completedOutcome.reasonCode(), "graduationDates", cond.id(), cond.origin(), quoteStatus, basis, resolvedRefDate, refEvent, cond.windowKind(), completedOutcome.sample());
        }

        if (scopedExpected.isEmpty()) {
            return new EligibilityCheckView(
                    "graduation", "unknown", "PROFILE_FACT_MISSING", "graduationDates", cond.id(), cond.origin(), quoteStatus, basis, resolvedRefDate, refEvent, null, null);
        }
        if (!cond.acceptsExpected()) {
            return new EligibilityCheckView(
                    "graduation", "unknown", "COMPLETED_GRADUATION_REQUIRED", "graduationDates", cond.id(), cond.origin(), quoteStatus, basis, resolvedRefDate, refEvent, cond.windowKind(), selectNewest(scopedExpected));
        }
        IntervalOutcome expectedOutcome = classifyInterval(scopedExpected, winStart, winEnd);
        return new EligibilityCheckView(
                "graduation", expectedOutcome.status(), expectedOutcome.reasonCode(), "graduationDates", cond.id(), cond.origin(), quoteStatus, basis, resolvedRefDate, refEvent, cond.windowKind(), expectedOutcome.sample());
    }

    private record IntervalOutcome(String status, String reasonCode, GraduationDateView sample) {}

    private static IntervalOutcome classifyInterval(
            List<GraduationDateView> candidates, LocalDate winStart, LocalDate winEnd) {
        LocalDate maxStart = candidates.stream()
                .map(EligibilityRules::toIntervalStart)
                .max(LocalDate::compareTo)
                .orElseThrow();
        List<GraduationDateView> possibleNewest = candidates.stream()
                .filter(c -> !toIntervalEnd(c).isBefore(maxStart))
                .toList();

        boolean sawPass = false;
        boolean sawFail = false;
        for (GraduationDateView c : possibleNewest) {
            LocalDate dStart = toIntervalStart(c);
            LocalDate dEnd = toIntervalEnd(c);
            if (!dStart.isBefore(winStart) && !dEnd.isAfter(winEnd)) {
                sawPass = true;
            } else if (dEnd.isBefore(winStart) || dStart.isAfter(winEnd)) {
                sawFail = true;
            } else {
                return new IntervalOutcome("unknown", "GRADUATION_PRECISION_STRADDLES_CUTOFF", c);
            }
        }
        if (sawPass && !sawFail) {
            return new IntervalOutcome("pass", "ELIGIBILITY_MET", possibleNewest.get(0));
        }
        if (sawFail && !sawPass) {
            return new IntervalOutcome("fail", "GRADUATION_OUTSIDE_WINDOW", possibleNewest.get(0));
        }
        return new IntervalOutcome("unknown", "GRADUATION_PRECISION_AMBIGUOUS_ORDERING", possibleNewest.get(0));
    }

    static EligibilityCheckView evaluateExperienceCaps(
            List<ExperienceCapView> conditions, String rawText, Profile profile) {
        if (conditions == null || conditions.isEmpty()) {
            return EligibilityCheckView.missingCondition("experience_cap");
        }
        EligibilityCheckView worst = null;
        for (ExperienceCapView cond : conditions) {
            EligibilityCheckView row = evaluateSingleExperienceCap(cond, rawText, profile);
            worst = pickWorst(worst, row);
        }
        return worst;
    }

    private static EligibilityCheckView evaluateSingleExperienceCap(
            ExperienceCapView cond, String rawText, Profile profile) {
        ConditionRecognizer.RecognitionResult rec = ConditionRecognizer.admitExperienceCap(cond, rawText);
        String quoteStatus = rec.quoteStatus();
        if (!rec.admitted()) {
            return new EligibilityCheckView(
                    "experience_cap", "unknown", rec.reasonCode(), "fullTimeExperienceMonths", cond.id(), cond.origin(), quoteStatus, null, null, null, cond.maxMonths(), profile.fullTimeExperienceMonths());
        }
        String scope = cond.scope() == null ? "" : cond.scope().trim().toLowerCase(Locale.ROOT);
        if (!scope.equals("total_full_time") && !scope.equals("total full-time") && !scope.equals("total full time")) {
            return new EligibilityCheckView(
                    "experience_cap", "unknown", "INCOMPARABLE_EXPERIENCE_SCOPE", "fullTimeExperienceMonths", cond.id(), cond.origin(), quoteStatus, null, null, null, cond.maxMonths(), profile.fullTimeExperienceMonths());
        }
        Integer months = profile.fullTimeExperienceMonths();
        if (months == null) {
            return new EligibilityCheckView(
                    "experience_cap", "unknown", "PROFILE_FACT_MISSING", "fullTimeExperienceMonths", cond.id(), cond.origin(), quoteStatus, null, null, null, cond.maxMonths(), null);
        }
        if (months <= cond.maxMonths()) {
            return new EligibilityCheckView(
                    "experience_cap", "pass", "ELIGIBILITY_MET", "fullTimeExperienceMonths", cond.id(), cond.origin(), quoteStatus, null, null, null, cond.maxMonths(), months);
        }
        return new EligibilityCheckView(
                "experience_cap", "fail", "EXPERIENCE_EXCEEDS_CAP", "fullTimeExperienceMonths", cond.id(), cond.origin(), quoteStatus, null, null, null, cond.maxMonths(), months);
    }

    private static GraduationDateView selectNewest(List<GraduationDateView> list) {
        GraduationDateView best = list.get(0);
        for (int i = 1; i < list.size(); i++) {
            GraduationDateView c = list.get(i);
            if (toIntervalEnd(c).isAfter(toIntervalEnd(best))) {
                best = c;
            }
        }
        return best;
    }

    private static LocalDate toIntervalStart(GraduationDateView g) {
        if (g.day() != null) {
            return LocalDate.of(g.year(), g.month(), g.day());
        }
        return YearMonth.of(g.year(), g.month()).atDay(1);
    }

    private static LocalDate toIntervalEnd(GraduationDateView g) {
        if (g.day() != null) {
            return LocalDate.of(g.year(), g.month(), g.day());
        }
        return YearMonth.of(g.year(), g.month()).atEndOfMonth();
    }
}
