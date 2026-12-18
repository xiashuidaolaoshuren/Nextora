package com.nextora.workspace.job;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class JobConditionParserTest {
    @Test
    void recognizesExplicitWorkRightsAndRejectsMistimedOrContradictoryQuotes() {
        var pr = JobConditionParser.parse("work_rights", "Hong Kong permanent residents only", "Hong Kong permanent residents only");
        assertThat(pr.parsed()).isTrue();
        assertThat(pr.value()).isInstanceOf(JobConditionParser.WorkRights.class);
        assertThat(((JobConditionParser.WorkRights) pr.value()).kind()).isEqualTo("permanent_residency");
        assertThat(JobConditionParser.parse("work_rights", "No sponsorship now or in the future",
                "Applicants must have no sponsorship now or in the future.").value())
                .isEqualTo(new JobConditionParser.WorkRights("no_sponsorship_now_or_future"));
        assertThat(JobConditionParser.parse("work_rights", "Permanent residency",
                "Permanent residency preferred.").parsed()).isFalse();
        assertThat(JobConditionParser.parse("work_rights", "No sponsorship",
                "Visa sponsorship available.").parsed()).isFalse();
        assertThat(JobConditionParser.parse("work_rights", "Work permission",
                "Must hold a valid HKID.").parsed()).isFalse();
    }

    @Test
    void recognizesOnlyComparableLanguageClaims() {
        assertThat(JobConditionParser.parse("language", "Fluent English", "Requirements: Fluent in English.").value())
                .isEqualTo(new JobConditionParser.Language("english", "fluent"));
        assertThat(JobConditionParser.parse("language", "熟練普通話", "熟練普通話").value())
                .isEqualTo(new JobConditionParser.Language("mandarin", "proficient"));
        assertThat(JobConditionParser.parse("language", "Fluent English", "Fluent spoken English.").parsed()).isFalse();
        assertThat(JobConditionParser.parse("language", "Fluent Chinese", "Fluent in Chinese.").parsed()).isFalse();
        assertThat(JobConditionParser.parse("language", "Basic English", "Fluent in English.").parsed()).isFalse();
        assertThat(JobConditionParser.parse("language", "Fluent English", "Fluent English preferred.").parsed()).isFalse();
    }

    @Test
    void recognizesGraduationWindowsWithoutInventingReferences() {
        var cohort = JobConditionParser.parse("graduation", "2026 graduates only", "Open to 2026 graduates only.");
        assertThat(cohort.value()).isEqualTo(new JobConditionParser.Graduation(false, "cohort", null, 2026, null, null, null, null, null));
        var relative = JobConditionParser.parse("graduation", "Graduated within the past two years", "須於過去兩年內畢業");
        assertThat(relative.parsed()).isTrue();
        assertThat(((JobConditionParser.Graduation) relative.value()).relativeMonths()).isEqualTo(24);
        assertThat(JobConditionParser.parse("graduation", "Recent graduates", "Fresh graduates welcome.").parsed()).isFalse();
        assertThat(JobConditionParser.parse("graduation", "2024 graduates", "We hired 2024 graduates last year.").parsed()).isFalse();
        assertThat(JobConditionParser.parse("graduation", "2026 graduates", "只限2025年畢業生").parsed()).isFalse();
    }

    @Test
    void recognizesOnlyInclusiveTotalFullTimeCaps() {
        var cap = JobConditionParser.parse("experience_cap", "No more than 2 years", "No more than two years of full-time work experience.");
        assertThat(cap.value()).isEqualTo(new JobConditionParser.ExperienceCap(24, "total_full_time"));
        assertThat(JobConditionParser.parse("experience_cap", "2 years", "不超過2年全職工作經驗").parsed()).isTrue();
        assertThat(JobConditionParser.parse("experience_cap", "2 years", "No more than 2 years of full-time accounting experience.").parsed()).isFalse();
        assertThat(JobConditionParser.parse("experience_cap", "2 years", "No more than 2 years of post-graduation experience.").parsed()).isFalse();
        assertThat(JobConditionParser.parse("experience_cap", "2 years", "No more than 999999999999999999999 years of full-time work experience").parsed()).isFalse();
        assertThat(JobConditionParser.parse("experience_cap", "2 years", "No more than 2 years of full-time work experience preferred.").parsed()).isFalse();
    }
}
