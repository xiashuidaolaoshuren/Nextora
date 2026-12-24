package com.nextora.workspace.job;

import com.nextora.workspace.llm.ExtractionDraft;
import com.nextora.workspace.llm.ExtractionDraft.Condition;
import com.nextora.workspace.llm.ExtractionDraft.Quoted;
import com.nextora.workspace.llm.ExtractionDraft.Requirement;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.nextora.workspace.job.JobDtos.*;
import static org.assertj.core.api.Assertions.assertThat;

class JobExtractionMergeTest {
    private static final String RAW = "Title: Engineer\nRecruiter: Bright Agency\nHiring Company: Acme Ltd\n"
            + "Fluent English required.\nNo more than 2 years of full-time work experience.\nBuild reliable systems.";

    private static ExtractionDraft draft(Quoted<String> title, Quoted<String> posterType, Quoted<String> posterName,
                                         Quoted<String> company, List<Condition> conditions, List<Requirement> requirements) {
        return new ExtractionDraft(title, company, posterName, posterType, null, null, null, null, null, null, null,
                conditions, requirements);
    }

    private static Job job(Map<String, String> origins, List<String> legacy, String title, String posterType,
                           List<LanguageRequirementView> langs) {
        Instant now = Instant.parse("2026-12-01T00:00:00Z");
        return new Job(UUID.randomUUID(), RAW, null, RAW, "manual", title, null, null, posterType, null, null,
                null, null, null, null, null, origins, List.of(), legacy, 1, List.of(), langs, List.of(), List.of(),
                List.of(), List.of(), now, now);
    }

    @Test
    void reviewOnlyProposalKeepsVerifiedSpanWithoutPromotingItsValue() {
        Job current = job(Map.of("title", "manual"), List.of(), "Candidate Title", null, List.of());
        ExtractionDraft d = draft(new Quoted<>("Model Title", "Title: Engineer"), null, null, null, List.of(), List.of());
        var result = JobExtractionMerge.merge(current, d);
        assertThat(result.fields().title()).isEqualTo("Candidate Title");
        var review = result.reviews().stream().filter(r -> r.field().equals("title")).findFirst().orElseThrow();
        assertThat(review.reviewState()).isEqualTo("needs_review");
        assertThat(review.quoteStatus()).isEqualTo("verified");
        assertThat(review.span()).isNotNull();
        assertThat(RAW.substring(review.span().start(), review.span().end())).isEqualTo("Title: Engineer");
    }

    @Test
    void extractionSupportsChinesePosterAndEmploymentMarkersWithoutGuessing() {
        String raw = "招聘機構：虛構人才顧問有限公司\r\n客戶：虛構海港服務有限公司\r\n職位：見習顧問\r\n全職\r\nHiring Company: Fictional Direct Ltd";
        Instant now = Instant.parse("2026-12-01T00:00:00Z");
        Job current = new Job(UUID.randomUUID(), raw, null, raw, "manual", null, null, null, null, null, null,
                null, null, null, null, null, Map.of(), List.of(), List.of(), 1, List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), now, now);
        ExtractionDraft d = new ExtractionDraft(
                new Quoted<>("見習顧問", "職位：見習顧問"),
                new Quoted<>("虛構海港服務有限公司", "客戶：虛構海港服務有限公司"),
                new Quoted<>("虛構人才顧問有限公司", "招聘機構：虛構人才顧問有限公司"),
                new Quoted<>("recruiter", "招聘機構：虛構人才顧問有限公司"),
                null, null, null, null, null, new Quoted<>("full_time", "全職"), null, List.of(), List.of());
        var result = JobExtractionMerge.merge(current, d);
        assertThat(result.fields().posterType()).isEqualTo("recruiter");
        assertThat(result.fields().posterName()).isEqualTo("虛構人才顧問有限公司");
        assertThat(result.fields().hiringCompany()).isEqualTo("虛構海港服務有限公司");
        assertThat(result.fields().employmentType()).isEqualTo("full_time");
        assertThat(result.reviews()).noneMatch(r -> r.reviewState().equals("needs_review"));

        ExtractionDraft wrong = new ExtractionDraft(null,
                new Quoted<>("Fictional Direct Ltd", "Hiring Company: Fictional Direct Ltd"),
                new Quoted<>("Fictional Direct Ltd", "Hiring Company: Fictional Direct Ltd"),
                new Quoted<>("recruiter", "Hiring Company: Fictional Direct Ltd"),
                null, null, null, null, null, new Quoted<>("full_time", "Hiring Company: Fictional Direct Ltd"),
                null, List.of(), List.of());
        var wrongResult = JobExtractionMerge.merge(current, wrong);
        assertThat(wrongResult.fields().posterType()).isNull();
        assertThat(wrongResult.fields().employmentType()).isNull();
    }

    @Test
    void extractionAcceptsOnlyOneUnambiguousRealDateForDeadline() {
        String raw = "Application deadline: 31 January 2027. Second date: 30 January 2027. Impossible: 31 February 2027.";
        Instant now = Instant.parse("2026-12-01T00:00:00Z");
        Job current = new Job(UUID.randomUUID(), raw, null, raw, "manual", null, null, null, null, null, null,
                null, null, null, null, null, Map.of(), List.of(), List.of(), 1, List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), now, now);
        ExtractionDraft valid = new ExtractionDraft(null, null, null, null, null, null, null, null,
                new Quoted<>("2027-01-31", "31 January 2027"), null, null, List.of(), List.of());
        var accepted = JobExtractionMerge.merge(current, valid);
        assertThat(accepted.fields().deadline()).isEqualTo("2027-01-31");
        assertThat(accepted.reviews()).anyMatch(r -> r.field().equals("deadline") && r.reviewState().equals("accepted"));

        ExtractionDraft ambiguous = new ExtractionDraft(null, null, null, null, null, null, null, null,
                new Quoted<>("2027-01-30", "31 January 2027 to 30 January 2027"), null, null, List.of(), List.of());
        var rejected = JobExtractionMerge.merge(current, ambiguous);
        assertThat(rejected.fields().deadline()).isNull();
        assertThat(rejected.reviews()).anyMatch(r -> r.field().equals("deadline")
                && r.reviewState().equals("needs_review") && r.quoteStatus().equals("unverified"));

        ExtractionDraft impossible = new ExtractionDraft(null, null, null, null, null, null, null, null,
                new Quoted<>("2027-02-31", "31 February 2027"), null, null, List.of(), List.of());
        var impossibleResult = JobExtractionMerge.merge(current, impossible);
        assertThat(impossibleResult.fields().deadline()).isNull();
        assertThat(impossibleResult.reviews()).anyMatch(r -> r.field().equals("deadline")
                && r.reasonCode().equals("INVALID_EXTRACTED_VALUE"));
    }

    @Test
    void extractionRetainsExplicitReferenceDateDegreeAndExpectedPolicy() {
        String raw = "Master's graduates within two years before 1 September 2026 may apply; expected graduation accepted.";
        Instant now = Instant.parse("2026-12-01T00:00:00Z");
        Job current = new Job(UUID.randomUUID(), raw, null, raw, "manual", null, null, null, null, null, null,
                null, null, null, null, null, Map.of(), List.of(), List.of(), 1, List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), now, now);
        ExtractionDraft d = draft(null, null, null, null,
                List.of(new Condition("graduation", "Relative graduation",
                        "Master's graduates within two years before 1 September 2026 may apply; expected graduation accepted.")),
                List.of());
        var result = JobExtractionMerge.merge(current, d);
        assertThat(result.graduationConditions()).singleElement().satisfies(condition -> {
            assertThat(condition.relativeMonths()).isEqualTo(24);
            assertThat(condition.referenceDate()).isEqualTo("2026-09-01");
            assertThat(condition.degreeLevel()).isEqualTo("master");
            assertThat(condition.acceptsExpected()).isTrue();
        });
    }

    @Test
    void separatesPosterFromHiringCompanyAndRejectsUnsupportedAttribution() {
        ExtractionDraft d = draft(new Quoted<>("Engineer", "Title: Engineer"),
                new Quoted<>("recruiter", "Recruiter: Bright Agency"),
                new Quoted<>("Bright Agency", "Recruiter: Bright Agency"),
                new Quoted<>("Bright Agency", "Recruiter: Bright Agency"), List.of(), List.of());
        var result = JobExtractionMerge.merge(job(Map.of(), List.of(), null, null, List.of()), d);
        assertThat(result.fields().title()).isEqualTo("Engineer");
        assertThat(result.fields().posterType()).isEqualTo("recruiter");
        assertThat(result.fields().posterName()).isEqualTo("Bright Agency");
        assertThat(result.fields().hiringCompany()).isNull();
        assertThat(result.reviews()).anyMatch(r -> r.field().equals("hiringCompany") && r.reviewState().equals("needs_review"));
    }

    @Test
    void protectsCandidateValuesAndLegacyBlanksWhileLeavingWeakSuggestionsReviewOnly() {
        Job current = job(Map.of("title", "manual"), List.of("district"), "My Title", null, List.of());
        ExtractionDraft d = draft(new Quoted<>("Model Title", "Title: Engineer"),
                new Quoted<>("unknown", "Recruiter: Bright Agency"),
                new Quoted<>("Bright Agency", "Recruiter: Bright Agency"),
                new Quoted<>("Acme Ltd", "Hiring Company: Acme Ltd"),
                List.of(),
                List.of(new Requirement("must_have", "Build reliable systems", "Build reliable systems."),
                        new Requirement("must_have", "Invented duty", "Not in the ad")));
        var result = JobExtractionMerge.merge(current, d);
        assertThat(result.fields().title()).isEqualTo("My Title");
        assertThat(result.origins().get("title")).isEqualTo("manual");
        assertThat(result.fields().district()).isNull();
        assertThat(result.legacy()).contains("district");
        assertThat(result.fields().hiringCompany()).isEqualTo("Acme Ltd");
        assertThat(result.requirements()).hasSize(1);
        assertThat(result.requirements().getFirst().text()).isEqualTo("Build reliable systems");
        assertThat(result.reviews()).anyMatch(r -> r.field().equals("requirements") && r.reviewState().equals("needs_review")
                && r.quoteStatus().equals("unverified") && r.span() == null);
        assertThat(result.status()).isEqualTo("needs_review");
    }

    @Test
    void protectsEditedOrClearedListsAndPreservesStableRequirementIds() {
        UUID manualId = UUID.randomUUID();
        UUID modelId = UUID.randomUUID();
        Job current = job(Map.of("requirements", "manual"), List.of("languageRequirements"), null, null, List.of());
        Job withReq = new Job(current.id(), current.rawText(), null, RAW, "manual", null, null, null, null, null, null,
                null, null, null, null, null, current.fieldOrigins(), List.of(), current.legacyAmbiguousFields(), 5,
                List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(new JobRequirementView(modelId, "Build reliable systems", "must_have", "extracted")),
                current.createdAt(), current.updatedAt());
        ExtractionDraft d = draft(null, null, null, null,
                List.of(new Condition("language", "Fluent English", "Fluent English required.")),
                List.of(new Requirement("nice_to_have", "Build reliable systems", "Build reliable systems."),
                        new Requirement("must_have", "New duty", "missing quote")));
        var result = JobExtractionMerge.merge(withReq, d);
        assertThat(result.languageRequirements()).isEmpty();
        assertThat(result.requirements()).anyMatch(r -> r.id().equals(modelId) && r.priority().equals("must_have"));
        assertThat(result.requirementsRevision()).isEqualTo(5);
        assertThat(result.origins().get("requirements")).isEqualTo("manual");
    }

    private static Job jobWithRaw(String raw) {
        Instant now = Instant.parse("2026-12-01T00:00:00Z");
        return new Job(UUID.randomUUID(), raw, null, raw, "manual", null, null, null, null, null, null,
                null, null, null, null, null, Map.of(), List.of(), List.of(), 1, List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), now, now);
    }

    @Test
    void extractionAcceptsCanonicalCodesAndIsoDeadlineFromMixedAd() {
        String raw = "Graduate Data Analyst\n"
                + "Harbour Example Recruitment, on behalf of Lantern Example Foods Limited\n"
                + "Hybrid, three days in the office\n"
                + "Full-time\n"
                + "Salary: HK$20,000 - HK$24,000 per month\n"
                + "Closing date: 15 January 2027\n";
        String attribution = "Harbour Example Recruitment, on behalf of Lantern Example Foods Limited";
        ExtractionDraft d = new ExtractionDraft(
                new Quoted<>("Graduate Data Analyst", "Graduate Data Analyst"),
                new Quoted<>("Lantern Example Foods Limited", attribution),
                new Quoted<>("Harbour Example Recruitment", attribution),
                new Quoted<>("recruiter", attribution),
                null,
                new Quoted<>("hybrid", "Hybrid, three days in the office"),
                new Quoted<>(20000, "Salary: HK$20,000 - HK$24,000 per month"),
                new Quoted<>(24000, "Salary: HK$20,000 - HK$24,000 per month"),
                new Quoted<>("2027-01-15", "Closing date: 15 January 2027"),
                new Quoted<>("full_time", "Full-time"),
                new Quoted<>("entry", "Graduate Data Analyst"),
                List.of(), List.of());
        var result = JobExtractionMerge.merge(jobWithRaw(raw), d);
        assertThat(result.fields().title()).isEqualTo("Graduate Data Analyst");
        assertThat(result.fields().hiringCompany()).isEqualTo("Lantern Example Foods Limited");
        assertThat(result.fields().posterName()).isEqualTo("Harbour Example Recruitment");
        assertThat(result.fields().posterType()).isEqualTo("recruiter");
        assertThat(result.fields().workMode()).isEqualTo("hybrid");
        assertThat(result.fields().salaryMinHkdMonthly()).isEqualTo(20000);
        assertThat(result.fields().salaryMaxHkdMonthly()).isEqualTo(24000);
        assertThat(result.fields().deadline()).isEqualTo("2027-01-15");
        assertThat(result.fields().employmentType()).isEqualTo("full_time");
        assertThat(result.fields().experienceLevel()).isEqualTo("entry");
        assertThat(result.reviews()).noneMatch(r -> r.reviewState().equals("needs_review"));
        for (String field : List.of("posterType", "workMode", "deadline", "employmentType", "experienceLevel")) {
            assertThat(result.reviews()).anyMatch(r -> r.field().equals(field)
                    && r.reviewState().equals("accepted") && r.quoteStatus().equals("verified") && r.span() != null);
        }
        assertThat(result.status()).isEqualTo("extracted");

        ExtractionDraft wrongLevel = new ExtractionDraft(null, null, null, null, null, null, null, null, null, null,
                new Quoted<>("senior", "Graduate Data Analyst"), List.of(), List.of());
        var wrong = JobExtractionMerge.merge(jobWithRaw(raw), wrongLevel);
        assertThat(wrong.fields().experienceLevel()).isNull();
        assertThat(wrong.reviews()).anyMatch(r -> r.field().equals("experienceLevel")
                && r.reviewState().equals("needs_review") && r.reasonCode().equals("QUOTE_MISMATCHES_VALUE"));
    }

    @Test
    void extractionSupportsChineseAndEnglishMarkersWithoutGuessing() {
        String raw = "職位：初級分析師\r\n混合工作模式\r\n招聘機構：虛構人才顧問有限公司（代客戶招聘）\r\n全職";
        ExtractionDraft d = new ExtractionDraft(null, null, null,
                new Quoted<>("recruiter", "招聘機構：虛構人才顧問有限公司（代客戶招聘）"),
                null, new Quoted<>("hybrid", "混合工作模式"), null, null, null,
                new Quoted<>("full_time", "全職"), new Quoted<>("junior", "職位：初級分析師"),
                List.of(), List.of());
        var result = JobExtractionMerge.merge(jobWithRaw(raw), d);
        assertThat(result.fields().posterType()).isEqualTo("recruiter");
        assertThat(result.fields().workMode()).isEqualTo("hybrid");
        assertThat(result.fields().employmentType()).isEqualTo("full_time");
        assertThat(result.fields().experienceLevel()).isEqualTo("junior");
        assertThat(result.reviews()).noneMatch(r -> r.reviewState().equals("needs_review"));

        ExtractionDraft wrong = new ExtractionDraft(null, null, null, null, null,
                new Quoted<>("remote", "混合工作模式"), null, null, null, null,
                new Quoted<>("senior", "職位：初級分析師"), List.of(), List.of());
        var wrongResult = JobExtractionMerge.merge(jobWithRaw(raw), wrong);
        assertThat(wrongResult.fields().workMode()).isNull();
        assertThat(wrongResult.fields().experienceLevel()).isNull();
        assertThat(wrongResult.reviews()).filteredOn(r -> r.reviewState().equals("needs_review"))
                .extracting(JobReviewView::field).containsExactlyInAnyOrder("workMode", "experienceLevel");
    }

    @Test
    void pendingRequirementProposalGetsStableItemIdWhileLegacyListReviewStaysUnkeyed() {
        ExtractionDraft d = draft(null, null, null, null, List.of(),
                List.of(new Requirement("must_have", "Invented duty", "Not in the ad")));
        var result = JobExtractionMerge.merge(job(Map.of(), List.of(), null, null, List.of()), d);
        var review = result.reviews().stream().filter(r -> r.field().equals("requirements")
                && r.reviewState().equals("needs_review")).findFirst().orElseThrow();
        assertThat(review.itemId()).isNotNull();
        assertThat(review.proposal()).isInstanceOf(Map.class);

        Job legacy = job(Map.of(), List.of("requirements"), null, null, List.of());
        ExtractionDraft legacyDraft = draft(null, null, null, null, List.of(),
                List.of(new Requirement("must_have", "Build reliable systems", "Build reliable systems.")));
        var legacyResult = JobExtractionMerge.merge(legacy, legacyDraft);
        var legacyReview = legacyResult.reviews().stream().filter(r -> r.field().equals("requirements")
                && r.reviewState().equals("needs_review")).findFirst().orElseThrow();
        assertThat(legacyReview.itemId()).isNull();
        assertThat(legacyReview.reasonCode()).isEqualTo("LEGACY_AMBIGUOUS");
    }

    @Test
    void derivesTypedConditionsOnlyFromRecognizedQuotesAndKeepsUnresolvedOnesReviewOnly() {
        ExtractionDraft d = draft(null, null, null, null,
                List.of(new Condition("language", "Fluent English", "Fluent English required."),
                        new Condition("experience_cap", "No more than 2 years", "No more than 2 years of full-time work experience."),
                        new Condition("work_rights", "Permanent residency", "Permanent residency preferred."),
                        new Condition("graduation", "Recent graduates", "Recent graduates welcome.")),
                List.of());
        var result = JobExtractionMerge.merge(job(Map.of(), List.of(), null, null, List.of()), d);
        assertThat(result.languageRequirements()).singleElement().satisfies(r -> {
            assertThat(r.language()).isEqualTo("english");
            assertThat(r.level()).isEqualTo("fluent");
            assertThat(r.origin()).isEqualTo("extracted");
        });
        assertThat(result.experienceCaps()).singleElement().satisfies(r -> assertThat(r.maxMonths()).isEqualTo(24));
        assertThat(result.workRightsRestrictions()).isEmpty();
        assertThat(result.graduationConditions()).isEmpty();
        assertThat(result.reviews()).filteredOn(r -> r.reviewState().equals("needs_review")).hasSize(2);
    }
}
