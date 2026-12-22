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
