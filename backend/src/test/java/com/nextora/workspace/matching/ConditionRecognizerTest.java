package com.nextora.workspace.matching;

import com.nextora.workspace.job.JobDtos.ExperienceCapView;
import com.nextora.workspace.job.JobDtos.GraduationConditionView;
import com.nextora.workspace.job.JobDtos.LanguageRequirementView;
import com.nextora.workspace.job.JobDtos.WorkRightsRestrictionView;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class ConditionRecognizerTest {

    static Stream<Arguments> workRightsFixtures() {
        return Stream.of(
                // Positives (EN / Traditional ZH)
                Arguments.of("permanent_residency", "Hong Kong permanent resident required.", "Must be a Hong Kong permanent resident required.", true),
                Arguments.of("permanent_residency", "必須為香港永久性居民", "職位要求：必須為香港永久性居民。", true),
                Arguments.of("work_permission", "Must be legally permitted to work in Hong Kong.", "Must be legally permitted to work in Hong Kong.", true),
                Arguments.of("work_permission", "須持有香港合法工作資格", "申請人須持有香港合法工作資格。", true),
                Arguments.of("work_permission", "Applicants without the right to work in Hong Kong may also apply.", "Applicants without the right to work in Hong Kong may also apply.", false),
                Arguments.of("work_permission", "right to work in Hong Kong", "Applicants without the right to work in Hong Kong may also apply.", false),
                Arguments.of("work_permission", "Must have the right to work in Hong Kong.", "Must have the right to work in Hong Kong.", true),
                Arguments.of("sponsorship_to_start", "No visa sponsorship will be provided.", "No visa sponsorship will be provided.", true),
                Arguments.of("sponsorship_to_start", "不提供工作簽證贊助", "本職位不提供工作簽證贊助。", true),
                Arguments.of("sponsorship_to_start", "We do not sponsor work visas at present or in the future.", "We do not sponsor work visas at present or in the future.", false),
                Arguments.of("no_sponsorship_now_or_future", "We do not sponsor work visas at present or in the future.", "We do not sponsor work visas at present or in the future.", true),
                Arguments.of("no_sponsorship_now_or_future", "We do not sponsor work visas in the future.", "We do not sponsor work visas in the future.", false),
                Arguments.of("permanent_residency", "Applicants must be Hong Kong permanent residents.", "Applicants must be Hong Kong permanent residents.", true),
                Arguments.of("permanent_residency", "Hong Kong permanent residents required.", "Requirements: Hong Kong permanent residents required.", true),
                Arguments.of("permanent_residency", "須為香港永久性居民", "申請資格：須為香港永久性居民。", true),
                Arguments.of("no_sponsorship_now_or_future", "We do not provide visa sponsorship now or in the future.", "We do not provide visa sponsorship now or in the future.", true),
                Arguments.of("sponsorship_to_start", "We do not provide visa sponsorship.", "We do not provide visa sponsorship.", true),
                Arguments.of("sponsorship_to_start", "No visa sponsorship provided.", "No visa sponsorship provided.", true),
                // Near misses: non-verbatim (case/script), optional, contradictory, mismatched
                Arguments.of("permanent_residency", "Applicants need not be Hong Kong permanent residents.", "Applicants need not be Hong Kong permanent residents.", false),
                Arguments.of("permanent_residency", "Must hold a valid HKID.", "Must hold a valid HKID.", false),
                Arguments.of("sponsorship_to_start", "We provide visa sponsorship.", "We provide visa sponsorship.", false),
                Arguments.of("permanent_residency", "hong kong permanent resident required.", "Hong Kong permanent resident required.", false),
                Arguments.of("permanent_residency", "必须为香港永久性居民", "必須為香港永久性居民", false),
                Arguments.of("permanent_residency", "Hong Kong permanent resident preferred.", "Hong Kong permanent resident preferred.", false),
                Arguments.of("sponsorship_to_start", "Visa sponsorship available.", "Visa sponsorship available.", false),
                Arguments.of("permanent_residency", "Must be legally permitted to work in Hong Kong.", "Must be legally permitted to work in Hong Kong.", false)
        );
    }

    @ParameterizedTest
    @MethodSource("workRightsFixtures")
    void extractedWorkRightsAdmission(String kind, String quote, String rawText, boolean expectedAdmitted) {
        var cond = new WorkRightsRestrictionView(UUID.randomUUID(), kind, null, quote, "extracted");
        var result = ConditionRecognizer.admitWorkRights(cond, rawText);
        assertThat(result.admitted()).isEqualTo(expectedAdmitted);
    }

    static Stream<Arguments> languageFixtures() {
        return Stream.of(
                Arguments.of("english", "fluent", "Fluent in English.", "Requirements: Fluent in English.", true),
                Arguments.of("english", "fluent", "流利英語", "語言要求：流利英語。", true),
                Arguments.of("cantonese", "fluent", "Native Cantonese", "Native Cantonese speaker required.", true),
                Arguments.of("mandarin", "proficient", "熟練普通話", "熟練普通話及英文", true),
                // Near misses
                Arguments.of("cantonese", "fluent", "Fluent in Chinese.", "Fluent in Chinese.", false),
                Arguments.of("english", "fluent", "Fluent in spoken English.", "Fluent in spoken English.", false),
                Arguments.of("english", "fluent", "Fluent English preferred.", "Fluent English preferred.", false)
        );
    }

    @ParameterizedTest
    @MethodSource("languageFixtures")
    void extractedLanguageAdmission(String lang, String level, String quote, String rawText, boolean expectedAdmitted) {
        var cond = new LanguageRequirementView(UUID.randomUUID(), lang, level, quote, "extracted");
        var result = ConditionRecognizer.admitLanguage(cond, rawText);
        assertThat(result.admitted()).isEqualTo(expectedAdmitted);
    }

    static Stream<Arguments> graduationFixtures() {
        return Stream.of(
                Arguments.of("cohort", 2026, null, "2026 graduates only.", "Open to 2026 graduates only.", true),
                Arguments.of("cohort", 2026, null, "只限2026年畢業生", "申請資格：只限2026年畢業生。", true),
                Arguments.of("relative", null, 12, "Graduated within 12 months.", "Graduated within 12 months.", true),
                Arguments.of("relative", null, 24, "Graduated within the past two years.", "Graduated within the past two years.", true),
                Arguments.of("relative", null, 24, "須於過去兩年內畢業", "申請資格：須於過去兩年內畢業。", true),
                // Near misses
                Arguments.of("cohort", 2024, null, "We hired 2024 graduates last year.", "We hired 2024 graduates last year.", false),
                Arguments.of("cohort", 2024, null, "Graduated before 2024.", "Graduated before 2024.", false),
                Arguments.of("cohort", 2026, null, "Fresh graduates welcome.", "Fresh graduates welcome.", false),
                Arguments.of("relative", null, 12, "Recent graduates preferred.", "Recent graduates preferred.", false)
        );
    }

    @ParameterizedTest
    @MethodSource("graduationFixtures")
    void extractedGraduationAdmission(String windowKind, Integer cohortYear, Integer relMonths, String quote, String rawText, boolean expectedAdmitted) {
        var cond = new GraduationConditionView(
                UUID.randomUUID(), false, windowKind, relMonths, cohortYear, null, null, null, null, null, quote, "extracted");
        var result = ConditionRecognizer.admitGraduation(cond, rawText);
        assertThat(result.admitted()).isEqualTo(expectedAdmitted);
    }

    static Stream<Arguments> experienceCapFixtures() {
        return Stream.of(
                Arguments.of(24, "total_full_time", "No more than 2 years of full-time work experience.", "No more than 2 years of full-time work experience.", true),
                Arguments.of(24, "total_full_time", "不超過2年全職工作經驗", "要求：不超過2年全職工作經驗。", true),
                Arguments.of(24, "total_full_time", "No more than two years of full-time work experience.", "No more than two years of full-time work experience.", true),
                Arguments.of(24, "total_full_time", "全職工作經驗不得超過兩年", "要求：全職工作經驗不得超過兩年。", true),
                // Near misses
                Arguments.of(24, "total_full_time", "No more than 2 years of full-time accounting experience.", "No more than 2 years of full-time accounting experience.", false),
                Arguments.of(24, "total_full_time", "No more than 2 years of post-graduation experience.", "No more than 2 years of post-graduation experience.", false),
                Arguments.of(24, "total_full_time", "No more than 2 years of full-time work experience preferred.", "No more than 2 years of full-time work experience preferred.", false),
                Arguments.of(24, "total_full_time", "No more than two years of full-time work experience after graduation.", "No more than two years of full-time work experience after graduation.", false),
                Arguments.of(24, "total_full_time", "No more than 2 years of full-time work experience as an accountant.", "No more than 2 years of full-time work experience as an accountant.", false)
        );
    }

    @org.junit.jupiter.api.Test
    void oldExtractedRelativeGraduationWithoutTheQuotedReferenceDateIsNotAdmitted() {
        String quote = "Graduated within two years before 1 September 2026.";
        var staleProjection = new GraduationConditionView(
                UUID.randomUUID(), false, "relative", 24, null, null, null, null, null, null, quote, "extracted");
        var result = ConditionRecognizer.admitGraduation(staleProjection, quote);
        assertThat(result.admitted()).isFalse();
        assertThat(result.reasonCode()).isEqualTo("QUOTE_MISMATCHES_CONDITION");
    }

    @org.junit.jupiter.api.Test
    void oldExtractedRelativeGraduationWithoutTheQuotedDegreeOrEventIsNotAdmitted() {
        String degreeQuote = "Bachelor's degree holders must have graduated within the past two years.";
        var missingDegree = new GraduationConditionView(
                UUID.randomUUID(), false, "relative", 24, null, null, null, null, null, null, degreeQuote, "extracted");
        assertThat(ConditionRecognizer.admitGraduation(missingDegree, degreeQuote).admitted()).isFalse();
        String deadlineQuote = "Graduated within two years before the application deadline.";
        var missingEvent = new GraduationConditionView(
                UUID.randomUUID(), false, "relative", 24, null, null, null, null, null, null, deadlineQuote, "extracted");
        assertThat(ConditionRecognizer.admitGraduation(missingEvent, deadlineQuote).admitted()).isFalse();
    }

    @ParameterizedTest
    @MethodSource("experienceCapFixtures")
    void extractedExperienceCapAdmission(int maxMonths, String scope, String quote, String rawText, boolean expectedAdmitted) {
        var cond = new ExperienceCapView(UUID.randomUUID(), maxMonths, scope, quote, "extracted");
        var result = ConditionRecognizer.admitExperienceCap(cond, rawText);
        assertThat(result.admitted()).isEqualTo(expectedAdmitted);
    }

    @org.junit.jupiter.api.Test
    void extractedGraduationYearRangeIsAdmittedOnlyWithTheQuotedDates() {
        String quote = "graduated in 2024 or 2025";
        var cond = new GraduationConditionView(UUID.randomUUID(), false, "date_range", null, null,
                "2024-01-01", "2025-12-31", null, null, null, quote, "extracted");
        assertThat(ConditionRecognizer.admitGraduation(cond, quote).admitted()).isTrue();
        var wider = new GraduationConditionView(UUID.randomUUID(), false, "date_range", null, null,
                "2023-01-01", "2025-12-31", null, null, null, quote, "extracted");
        assertThat(ConditionRecognizer.admitGraduation(wider, quote).admitted()).isFalse();
    }

    @org.junit.jupiter.api.Test
    void eachLanguageOfAMultiLanguageQuoteIsAdmittedOnItsOwn() {
        String quote = "Fluent in Cantonese and English; good command of written Chinese";
        for (String language : new String[] {"cantonese", "english"}) {
            var cond = new LanguageRequirementView(UUID.randomUUID(), language, "fluent", quote, "extracted");
            assertThat(ConditionRecognizer.admitLanguage(cond, quote).admitted()).as(language).isTrue();
        }
        var mandarin = new LanguageRequirementView(UUID.randomUUID(), "mandarin", "fluent", quote, "extracted");
        assertThat(ConditionRecognizer.admitLanguage(mandarin, quote).admitted()).isFalse();
    }
}
