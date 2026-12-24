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
        assertThat(JobConditionParser.parse("work_rights", "No sponsorship now or in the future",
                "We do not sponsor work visas at present or in the future.").value())
                .isEqualTo(new JobConditionParser.WorkRights("no_sponsorship_now_or_future"));
        assertThat(JobConditionParser.parse("work_rights", "No sponsorship in the future",
                "We do not sponsor work visas in the future.").parsed()).isFalse();
        assertThat(JobConditionParser.parse("work_rights", "No sponsorship",
                "本職位不提供工作簽證。").value())
                .isEqualTo(new JobConditionParser.WorkRights("sponsorship_to_start"));
        assertThat(JobConditionParser.parse("work_rights", "Work permission",
                "Must hold a valid HKID.").parsed()).isFalse();
        assertThat(JobConditionParser.parse("work_rights", "Work permission",
                "Applicants without the right to work in Hong Kong may also apply.").parsed()).isFalse();
        assertThat(JobConditionParser.parse("work_rights", "Work permission",
                "right to work in Hong Kong").parsed()).isFalse();
        assertThat(JobConditionParser.parse("work_rights", "Work permission",
                "Must have the right to work in Hong Kong.").value())
                .isEqualTo(new JobConditionParser.WorkRights("work_permission"));
    }

    @Test
    void negatedEnglishSponsorshipMarkersAreNotTreatedAsOffers() {
        assertThat(JobConditionParser.parse("work_rights", "No sponsorship now or in the future",
                "We do not provide visa sponsorship now or in the future.").value())
                .isEqualTo(new JobConditionParser.WorkRights("no_sponsorship_now_or_future"));
        assertThat(JobConditionParser.parse("work_rights", "No sponsorship",
                "We do not provide visa sponsorship.").value())
                .isEqualTo(new JobConditionParser.WorkRights("sponsorship_to_start"));
        assertThat(JobConditionParser.parse("work_rights", "No sponsorship",
                "We cannot offer visa sponsorship.").value())
                .isEqualTo(new JobConditionParser.WorkRights("sponsorship_to_start"));
        assertThat(JobConditionParser.parse("work_rights", "No sponsorship",
                "No visa sponsorship provided.").value())
                .isEqualTo(new JobConditionParser.WorkRights("sponsorship_to_start"));
        assertThat(JobConditionParser.parse("work_rights", "No sponsorship",
                "No sponsorship available.").value())
                .isEqualTo(new JobConditionParser.WorkRights("sponsorship_to_start"));
        assertThat(JobConditionParser.parse("work_rights", "No sponsorship now or in the future",
                "We don\u2019t offer visa sponsorship now or in the future.").value())
                .isEqualTo(new JobConditionParser.WorkRights("no_sponsorship_now_or_future"));
    }

    @Test
    void recognizesPassiveAndChineseSponsorshipRefusals() {
        assertThat(JobConditionParser.parse("work_rights", "No sponsorship", "Visa sponsorship is not available.").value())
                .isEqualTo(new JobConditionParser.WorkRights("sponsorship_to_start"));
        assertThat(JobConditionParser.parse("work_rights", "No sponsorship", "Visa sponsorship will not be provided.").value())
                .isEqualTo(new JobConditionParser.WorkRights("sponsorship_to_start"));
        assertThat(JobConditionParser.parse("work_rights", "No sponsorship", "Sponsorship is unavailable for this role.").value())
                .isEqualTo(new JobConditionParser.WorkRights("sponsorship_to_start"));
        assertThat(JobConditionParser.parse("work_rights", "No sponsorship", "無簽證贊助。").value())
                .isEqualTo(new JobConditionParser.WorkRights("sponsorship_to_start"));
        assertThat(JobConditionParser.parse("work_rights", "No sponsorship", "无签证赞助。").value())
                .isEqualTo(new JobConditionParser.WorkRights("sponsorship_to_start"));
    }

    @Test
    void recognizesNoSponsorshipNowOrFutureClaimsWithGeneralPresentAndFutureWording() {
        assertThat(JobConditionParser.parse("work_rights", "No visa sponsorship at present or in the future",
                "We do not provide visa sponsorship now or in the future.").value())
                .isEqualTo(new JobConditionParser.WorkRights("no_sponsorship_now_or_future"));
        assertThat(JobConditionParser.parse("work_rights", "No sponsorship currently or later",
                "We do not provide visa sponsorship now or in the future.").value())
                .isEqualTo(new JobConditionParser.WorkRights("no_sponsorship_now_or_future"));
    }

    @Test
    void genuineOrMixedSponsorshipOffersStillContradictNoSponsorship() {
        assertThat(JobConditionParser.parse("work_rights", "No sponsorship",
                "We provide visa sponsorship.").reasonCode()).isEqualTo("QUOTE_CONTRADICTS_CONDITION");
        assertThat(JobConditionParser.parse("work_rights", "No sponsorship",
                "Visa sponsorship available.").reasonCode()).isEqualTo("QUOTE_CONTRADICTS_CONDITION");
        assertThat(JobConditionParser.parse("work_rights", "No sponsorship",
                "We do not provide visa sponsorship for interns, but we will sponsor full-time staff.").reasonCode())
                .isEqualTo("QUOTE_CONTRADICTS_CONDITION");
    }

    @Test
    void recognizesMandatoryPermanentResidencyInSingularPluralAndChineseForms() {
        for (String quote : new String[]{
                "Applicants must be Hong Kong permanent residents.",
                "Hong Kong permanent residents required.",
                "Only Hong Kong permanent residents may apply.",
                "This role is limited to Hong Kong permanent residents.",
                "Must be a permanent resident of Hong Kong.",
                "Permanent residents of Hong Kong only.",
                "必須為香港永久性居民",
                "須為香港永久性居民",
                "只限香港永久性居民",
                "仅限香港永久性居民",
                "必须为香港永久性居民"}) {
            assertThat(JobConditionParser.parse("work_rights", "Permanent residency", quote).value())
                    .as(quote).isEqualTo(new JobConditionParser.WorkRights("permanent_residency"));
        }
        for (String quote : new String[]{
                "Applicants need not be Hong Kong permanent residents.",
                "Applicants are not required to be Hong Kong permanent residents.",
                "The role is not limited to Hong Kong permanent residents.",
                "Applicants do not need to be Hong Kong permanent residents.",
                "Non-permanent residents may also apply.",
                "毋須為香港永久性居民",
                "Must hold a valid HKID.",
                "Permanent residency preferred."}) {
            assertThat(JobConditionParser.parse("work_rights", "Permanent residency", quote).parsed()).as(quote).isFalse();
        }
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
        var dated = JobConditionParser.parse("graduation", "Graduated within two years",
                "Graduated within two years before 1 September 2026.");
        assertThat(dated.parsed()).isTrue();
        assertThat(((JobConditionParser.Graduation) dated.value()).referenceDate()).isEqualTo("2026-09-01");
        var iso = JobConditionParser.parse("graduation", "Graduated within 24 months",
                "Graduated within 24 months before 2026-09-01.");
        assertThat(((JobConditionParser.Graduation) iso.value()).referenceDate()).isEqualTo("2026-09-01");
        var chinese = JobConditionParser.parse("graduation", "兩年內畢業",
                "須於兩年內畢業，以2026年9月1日為準。");
        assertThat(((JobConditionParser.Graduation) chinese.value()).referenceDate()).isEqualTo("2026-09-01");
        assertThat(((JobConditionParser.Graduation) chinese.value()).relativeMonths()).isEqualTo(24);
        var deadline = JobConditionParser.parse("graduation", "Graduated within two years",
                "Graduated within two years before the application deadline.");
        assertThat(((JobConditionParser.Graduation) deadline.value()).referenceEvent()).isEqualTo("application_deadline");
        assertThat(((JobConditionParser.Graduation) deadline.value()).referenceDate()).isNull();
        var datedDeadline = JobConditionParser.parse("graduation", "Graduated within two years",
                "Graduated within two years before the application deadline on 1 September 2026.");
        assertThat(((JobConditionParser.Graduation) datedDeadline.value()).referenceDate()).isEqualTo("2026-09-01");
        var unknownEvent = JobConditionParser.parse("graduation", "Graduated within two years",
                "Graduated within two years before the start date.");
        assertThat(((JobConditionParser.Graduation) unknownEvent.value()).referenceEvent()).isEqualTo("start_date");
        var bachelor = JobConditionParser.parse("graduation", "Graduated within two years",
                "Bachelor's degree holders must have graduated within the past two years.");
        assertThat(((JobConditionParser.Graduation) bachelor.value()).degreeLevel()).isEqualTo("bachelor");
        var ambiguousDegree = JobConditionParser.parse("graduation", "Graduated within two years",
                "Bachelor's or Master's degree holders must have graduated within the past two years.");
        assertThat(ambiguousDegree.parsed()).isFalse();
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
        assertThat(JobConditionParser.parse("experience_cap", "2 years", "No more than two years of full-time work experience after graduation.").parsed()).isFalse();
        assertThat(JobConditionParser.parse("experience_cap", "2 years", "After graduation, no more than 2 years of full-time work experience.").parsed()).isFalse();
        assertThat(JobConditionParser.parse("experience_cap", "2 years", "No more than 2 years of full-time work experience as an accountant.").parsed()).isFalse();
        assertThat(JobConditionParser.parse("experience_cap", "2 years", "No more than 2 years of full-time work experience in accounting.").parsed()).isFalse();
        assertThat(JobConditionParser.parse("experience_cap", "2 years", "畢業後不超過2年全職工作經驗").parsed()).isFalse();
    }
}
