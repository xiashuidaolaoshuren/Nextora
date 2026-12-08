package com.nextora.workspace.matching;

import com.nextora.workspace.job.JobDtos.ExperienceCapView;
import com.nextora.workspace.job.JobDtos.GraduationConditionView;
import com.nextora.workspace.job.JobDtos.LanguageRequirementView;
import com.nextora.workspace.job.JobDtos.WorkRightsRestrictionView;
import com.nextora.workspace.profile.ProfileDtos.GraduationDateView;
import com.nextora.workspace.profile.ProfileDtos.LanguageAbilityView;
import com.nextora.workspace.profile.ProfileDtos.Profile;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class EligibilityRulesTest {

    private static final LocalDate ASSESSMENT_DATE = LocalDate.of(2026, 12, 2);

    private static Profile profile(
            Boolean hkPr,
            String workPermission,
            Boolean sponsorshipToStart,
            String visaStatus,
            String restrictionNotes) {
        return new Profile(
                hkPr,
                workPermission,
                sponsorshipToStart,
                visaStatus,
                null,
                restrictionNotes,
                List.of(),
                null,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                null,
                null,
                null);
    }

    @Test
    void hkWorkRightsConsultOnlyRelevantFactAndHandleRestrictionsAndNowOrFuture() {
        UUID condId = UUID.randomUUID();

        // permanent_residency ignores workPermission=yes and sponsorshipToStart=false
        var prCond = new WorkRightsRestrictionView(condId, "permanent_residency", null, null, "manual");
        assertThat(EligibilityRules.evaluateWorkRights(List.of(prCond), null, profile(null, "yes", false, "PR", "none")).getFirst().status())
                .isEqualTo("unknown");
        assertThat(EligibilityRules.evaluateWorkRights(List.of(prCond), null, profile(false, "yes", false, null, null)).getFirst().status())
                .isEqualTo("fail");
        assertThat(EligibilityRules.evaluateWorkRights(List.of(prCond), null, profile(true, null, null, null, null)).getFirst().status())
                .isEqualTo("pass");

        // work_permission ignores hkPr=true; yes_with_restrictions stays unknown regardless of notes
        var wpCond = new WorkRightsRestrictionView(condId, "work_permission", "current", null, "manual");
        assertThat(EligibilityRules.evaluateWorkRights(List.of(wpCond), null, profile(true, null, false, null, null)).getFirst().status())
                .isEqualTo("unknown");
        assertThat(EligibilityRules.evaluateWorkRights(List.of(wpCond), null, profile(true, "yes_with_restrictions", false, "IANG", "full-time allowed")).getFirst().status())
                .isEqualTo("unknown");
        assertThat(EligibilityRules.evaluateWorkRights(List.of(wpCond), null, profile(true, "no", false, null, null)).getFirst().status())
                .isEqualTo("fail");
        assertThat(EligibilityRules.evaluateWorkRights(List.of(wpCond), null, profile(null, "yes", null, null, null)).getFirst().status())
                .isEqualTo("pass");

        // qualifying/unsupported timing on work_permission stays unknown
        var wpFuture = new WorkRightsRestrictionView(condId, "work_permission", "after_probation", null, "manual");
        assertThat(EligibilityRules.evaluateWorkRights(List.of(wpFuture), null, profile(true, "yes", false, null, null)).getFirst().status())
                .isEqualTo("unknown");

        // sponsorship_to_start consults only sponsorshipToStart
        var spCond = new WorkRightsRestrictionView(condId, "sponsorship_to_start", null, null, "manual");
        assertThat(EligibilityRules.evaluateWorkRights(List.of(spCond), null, profile(false, "no", null, null, null)).getFirst().status())
                .isEqualTo("unknown");
        assertThat(EligibilityRules.evaluateWorkRights(List.of(spCond), null, profile(false, "yes", true, null, null)).getFirst().status())
                .isEqualTo("fail");
        assertThat(EligibilityRules.evaluateWorkRights(List.of(spCond), null, profile(false, "no", false, null, null)).getFirst().status())
                .isEqualTo("pass");

        // no_sponsorship_now_or_future: fail on sponsorshipToStart=true, unknown on false or null
        var nowOrFuture = new WorkRightsRestrictionView(condId, "no_sponsorship_now_or_future", null, null, "manual");
        assertThat(EligibilityRules.evaluateWorkRights(List.of(nowOrFuture), null, profile(false, "yes", true, null, null)).getFirst().status())
                .isEqualTo("fail");
        assertThat(EligibilityRules.evaluateWorkRights(List.of(nowOrFuture), null, profile(true, "yes", false, null, null)).getFirst().status())
                .isEqualTo("unknown");
        assertThat(EligibilityRules.evaluateWorkRights(List.of(nowOrFuture), null, profile(true, "yes", null, null, null)).getFirst().status())
                .isEqualTo("unknown");
    }

    @Test
    void negatedResidencyQuoteDoesNotConflict() {
        String quote = "You do not need to be a permanent resident.";
        var cond = new WorkRightsRestrictionView(UUID.randomUUID(), "permanent_residency", "current", quote, "extracted");
        var row = EligibilityRules.evaluateWorkRights(
                List.of(cond), quote, profile(false, "yes", false, null, null)).getFirst();
        assertThat(row.status()).isEqualTo("unknown");
    }

    @Test
    void languageEqualityOrderingMissingAmbiguousAndModality() {
        UUID condId = UUID.randomUUID();
        var prof = new Profile(
                null, null, null, null, null, null, List.of(), null,
                List.of(
                        new LanguageAbilityView("English", "proficient"),
                        new LanguageAbilityView("Cantonese", "fluent"),
                        new LanguageAbilityView("Mandarin", "basic")),
                List.of(), List.of(), List.of(), List.of(), null, null, null);

        // Aliases & level ordering: English proficient meets conversational/proficient, fails fluent
        assertThat(EligibilityRules.evaluateLanguages(
                List.of(new LanguageRequirementView(condId, "英文", "conversational", null, "manual")), null, prof).getFirst().status())
                .isEqualTo("pass");
        assertThat(EligibilityRules.evaluateLanguages(
                List.of(new LanguageRequirementView(condId, "English", "proficient", null, "manual")), null, prof).getFirst().status())
                .isEqualTo("pass");
        assertThat(EligibilityRules.evaluateLanguages(
                List.of(new LanguageRequirementView(condId, "English", "fluent", null, "manual")), null, prof).getFirst().status())
                .isEqualTo("fail");

        // Cantonese alias 廣東話 meets fluent; Mandarin alias 普通話 basic fails conversational
        assertThat(EligibilityRules.evaluateLanguages(
                List.of(new LanguageRequirementView(condId, "廣東話", "fluent", null, "manual")), null, prof).getFirst().status())
                .isEqualTo("pass");
        assertThat(EligibilityRules.evaluateLanguages(
                List.of(new LanguageRequirementView(condId, "普通話", "conversational", null, "manual")), null, prof).getFirst().status())
                .isEqualTo("fail");

        // Omitted language in profile -> unknown (not fail)
        assertThat(EligibilityRules.evaluateLanguages(
                List.of(new LanguageRequirementView(condId, "Japanese", "basic", null, "manual")), null, prof).getFirst().status())
                .isEqualTo("unknown");

        // Generic "Chinese" / "中文" -> unknown (never assumed Cantonese/Mandarin)
        assertThat(EligibilityRules.evaluateLanguages(
                List.of(new LanguageRequirementView(condId, "Chinese", "fluent", null, "manual")), null, prof).getFirst().status())
                .isEqualTo("unknown");

        // Spoken/written-only modality -> unknown (incomparable to general profile level)
        assertThat(EligibilityRules.evaluateLanguages(
                List.of(new LanguageRequirementView(condId, "spoken English", "fluent", null, "manual")), null, prof).getFirst().status())
                .isEqualTo("unknown");
    }

    @Test
    void cohortAndDateRangeSelectNewestCompletedDegreeInScope() {
        UUID condId = UUID.randomUUID();
        var prof = new Profile(
                null, null, null, null, null, null,
                List.of(
                        new GraduationDateView("bachelor", "completed", 2022, 6, 15),
                        new GraduationDateView("master", "completed", 2025, 6, 15)),
                null, List.of(), List.of(), List.of(), List.of(), List.of(), null, null, null);

        // Unspecified degreeLevel -> selects newest completed (Master's 2025)
        var cohort2025Any = new GraduationConditionView(
                condId, false, "cohort", null, 2025, null, null, null, null, null, null, "manual");
        assertThat(EligibilityRules.evaluateGraduation(List.of(cohort2025Any), null, null, prof, ASSESSMENT_DATE).getFirst().status())
                .isEqualTo("pass");

        // Specified degreeLevel = bachelor -> selects Bachelor's 2022, fails cohort 2025
        var cohort2025Bachelor = new GraduationConditionView(
                condId, false, "cohort", null, 2025, null, null, "bachelor", null, null, null, "manual");
        assertThat(EligibilityRules.evaluateGraduation(List.of(cohort2025Bachelor), null, null, prof, ASSESSMENT_DATE).getFirst().status())
                .isEqualTo("fail");

        // date_range inclusive bounds
        var rangePass = new GraduationConditionView(
                condId, false, "date_range", null, null, "2025-06-15", "2026-06-15", null, null, null, null, "manual");
        assertThat(EligibilityRules.evaluateGraduation(List.of(rangePass), null, null, prof, ASSESSMENT_DATE).getFirst().status())
                .isEqualTo("pass");

        var rangeFail = new GraduationConditionView(
                condId, false, "date_range", null, null, "2026-01-01", "2026-12-31", null, null, null, null, "manual");
        assertThat(EligibilityRules.evaluateGraduation(List.of(rangeFail), null, null, prof, ASSESSMENT_DATE).getFirst().status())
                .isEqualTo("fail");
    }

    @Test
    void expectedGraduationPolicyNeverTreatsExpectedAsCompleted() {
        UUID condId = UUID.randomUUID();
        // Overdue expected 2024 degree (never becomes completed)
        var overdueExpectedOnly = new Profile(
                null, null, null, null, null, null,
                List.of(new GraduationDateView("bachelor", "expected", 2024, 6, 15)),
                null, List.of(), List.of(), List.of(), List.of(), List.of(), null, null, null);

        // Completed required (acceptsExpected = false), cohort 2025 -> expected-only in 2024 stays unknown (not fail, not pass)
        var reqCompleted2025 = new GraduationConditionView(
                condId, false, "cohort", null, 2025, null, null, "bachelor", null, null, null, "manual");
        var resUnknown = EligibilityRules.evaluateGraduation(List.of(reqCompleted2025), null, null, overdueExpectedOnly, ASSESSMENT_DATE);
        assertThat(resUnknown.getFirst().status()).isEqualTo("unknown");
        assertThat(resUnknown.getFirst().reasonCode()).isEqualTo("COMPLETED_GRADUATION_REQUIRED");

        // Accepts expected (acceptsExpected = true), cohort 2026, expected 2026 -> pass
        var expected2026 = new Profile(
                null, null, null, null, null, null,
                List.of(new GraduationDateView("bachelor", "expected", 2026, 6, 15)),
                null, List.of(), List.of(), List.of(), List.of(), List.of(), null, null, null);
        var acceptsExpected2026 = new GraduationConditionView(
                condId, true, "cohort", null, 2026, null, null, "bachelor", null, null, null, "manual");
        assertThat(EligibilityRules.evaluateGraduation(List.of(acceptsExpected2026), null, null, expected2026, ASSESSMENT_DATE).getFirst().status())
                .isEqualTo("pass");

        // Accepts expected (acceptsExpected = true), cohort 2026, expected 2024 -> fail
        assertThat(EligibilityRules.evaluateGraduation(List.of(acceptsExpected2026), null, null, overdueExpectedOnly, ASSESSMENT_DATE).getFirst().status())
                .isEqualTo("fail");
    }

    @Test
    void relativeGraduationResolvesExplicitDateOrEventAndLeavesUndatedEventUnknown() {
        UUID condId = UUID.randomUUID();
        var prof = new Profile(
                null, null, null, null, null, null,
                List.of(new GraduationDateView("bachelor", "completed", 2025, 6, 15)),
                null, List.of(), List.of(), List.of(), List.of(), List.of(), null, null, null);

        // Explicit referenceDate -> job_date
        var explicitDate = new GraduationConditionView(
                condId, false, "relative", 12, null, null, null, null, "2026-06-15", "onboarding_date", null, "manual");
        var r1 = EligibilityRules.evaluateGraduation(List.of(explicitDate), null, null, prof, ASSESSMENT_DATE);
        assertThat(r1.getFirst().status()).isEqualTo("pass");
        assertThat(r1.getFirst().basis()).isEqualTo("job_date");
        assertThat(r1.getFirst().referenceDate()).isEqualTo(LocalDate.of(2026, 6, 15));
        assertThat(r1.getFirst().referenceEvent()).isEqualTo("onboarding_date");

        // application_deadline resolves from jobDeadline -> job_event
        var deadlineEvent = new GraduationConditionView(
                condId, false, "relative", 12, null, null, null, null, null, "application_deadline", null, "manual");
        var r2 = EligibilityRules.evaluateGraduation(List.of(deadlineEvent), "2026-06-15", null, prof, ASSESSMENT_DATE);
        assertThat(r2.getFirst().status()).isEqualTo("pass");
        assertThat(r2.getFirst().basis()).isEqualTo("job_event");
        assertThat(r2.getFirst().referenceDate()).isEqualTo(LocalDate.of(2026, 6, 15));

        // application_deadline without jobDeadline -> unresolved_event (unknown, does not fall back to assessmentDate)
        var r3 = EligibilityRules.evaluateGraduation(List.of(deadlineEvent), null, null, prof, ASSESSMENT_DATE);
        assertThat(r3.getFirst().status()).isEqualTo("unknown");
        assertThat(r3.getFirst().basis()).isEqualTo("unresolved_event");

        // Undated custom event -> unresolved_event (unknown)
        var customEvent = new GraduationConditionView(
                condId, false, "relative", 12, null, null, null, null, null, "onboarding_date", null, "manual");
        var r4 = EligibilityRules.evaluateGraduation(List.of(customEvent), "2026-06-15", null, prof, ASSESSMENT_DATE);
        assertThat(r4.getFirst().status()).isEqualTo("unknown");
        assertThat(r4.getFirst().basis()).isEqualTo("unresolved_event");
    }

    @Test
    void monthPrecisionStraddlingCutoffReturnsUnknown() {
        UUID condId = UUID.randomUUID();
        var monthOnly = new Profile(
                null, null, null, null, null, null,
                List.of(new GraduationDateView("bachelor", "completed", 2025, 6, null)),
                null, List.of(), List.of(), List.of(), List.of(), List.of(), null, null, null);

        // Cutoff at 2025-06-15 straddles June 2025 [2025-06-01..2025-06-30] -> unknown
        var straddlesStart = new GraduationConditionView(
                condId, false, "date_range", null, null, "2025-06-15", "2026-06-15", null, null, null, null, "manual");
        var res = EligibilityRules.evaluateGraduation(List.of(straddlesStart), null, null, monthOnly, ASSESSMENT_DATE);
        assertThat(res.getFirst().status()).isEqualTo("unknown");
        assertThat(res.getFirst().reasonCode()).isEqualTo("GRADUATION_PRECISION_STRADDLES_CUTOFF");

        // Wholly inside [2025-06-01..2025-06-30] -> pass
        var whollyIn = new GraduationConditionView(
                condId, false, "date_range", null, null, "2025-06-01", "2025-06-30", null, null, null, null, "manual");
        assertThat(EligibilityRules.evaluateGraduation(List.of(whollyIn), null, null, monthOnly, ASSESSMENT_DATE).getFirst().status())
                .isEqualTo("pass");

        // Wholly outside [2025-07-01..2025-12-31] -> fail
        var whollyOut = new GraduationConditionView(
                condId, false, "date_range", null, null, "2025-07-01", "2025-12-31", null, null, null, null, "manual");
        assertThat(EligibilityRules.evaluateGraduation(List.of(whollyOut), null, null, monthOnly, ASSESSMENT_DATE).getFirst().status())
                .isEqualTo("fail");
    }

    @Test
    void experienceCapInclusiveZeroEqualityAndIncomparableScope() {
        UUID condId = UUID.randomUUID();
        var cap24 = new ExperienceCapView(condId, 24, "total_full_time", null, "manual");

        assertThat(EligibilityRules.evaluateExperienceCaps(List.of(cap24), null, profileWithExp(0)).getFirst().status()).isEqualTo("pass");
        assertThat(EligibilityRules.evaluateExperienceCaps(List.of(cap24), null, profileWithExp(24)).getFirst().status()).isEqualTo("pass");
        assertThat(EligibilityRules.evaluateExperienceCaps(List.of(cap24), null, profileWithExp(25)).getFirst().status()).isEqualTo("fail");
        assertThat(EligibilityRules.evaluateExperienceCaps(List.of(cap24), null, profileWithExp(null)).getFirst().status()).isEqualTo("unknown");

        // Absent, post_graduation, or role-specific scopes stay unknown
        assertThat(EligibilityRules.evaluateExperienceCaps(
                List.of(new ExperienceCapView(condId, 24, null, null, "manual")), null, profileWithExp(25)).getFirst().status())
                .isEqualTo("unknown");
        assertThat(EligibilityRules.evaluateExperienceCaps(
                List.of(new ExperienceCapView(condId, 24, "post_graduation", null, "manual")), null, profileWithExp(25)).getFirst().status())
                .isEqualTo("unknown");
        assertThat(EligibilityRules.evaluateExperienceCaps(
                List.of(new ExperienceCapView(condId, 24, "in_accounting", null, "manual")), null, profileWithExp(25)).getFirst().status())
                .isEqualTo("unknown");
    }

    private static Profile profileWithExp(Integer months) {
        return new Profile(
                null, null, null, null, null, null, List.of(), months,
                List.of(), List.of(), List.of(), List.of(), List.of(), null, null, null);
    }
}
