package com.nextora.workspace.matching;

import com.nextora.workspace.llm.FitDraft;
import com.nextora.workspace.llm.FitSource;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class FitMappingValidatorTest {

    private static final UUID R1 = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID R2 = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID R3 = UUID.fromString("00000000-0000-0000-0000-000000000003");
    private static final UUID E1 = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID E2 = UUID.fromString("10000000-0000-0000-0000-000000000002");

    private static FitSource source() {
        return new FitSource(
                List.of(new FitSource.Requirement(R1, "SQL"), new FitSource.Requirement(R2, "Python"),
                        new FitSource.Requirement(R3, "Excel")),
                List.of(new FitSource.Claim(E1, "skill", "SQL", "Built queries"),
                        new FitSource.Claim(E2, "project", "Python", "Wrote scripts")));
    }

    @Test
    void projectsValidRowsByRequirementIdInJobOrder() {
        List<MatchDtos.FitMappingView> rows = FitMappingValidator.validate(source(), new FitDraft(List.of(
                new FitDraft.Mapping(R3, "none", List.of(), "No spreadsheet evidence."),
                new FitDraft.Mapping(R1, "direct", List.of(E1), "Built queries."),
                new FitDraft.Mapping(R2, "transferable", List.of(E2), "Wrote scripts."))));

        assertThat(rows).hasSize(3);
        assertThat(rows).extracting(MatchDtos.FitMappingView::requirementId).containsExactly(R1, R2, R3);
        assertThat(rows).extracting(MatchDtos.FitMappingView::support)
                .containsExactly("direct", "transferable", "none");
        assertThat(rows.get(0).evidenceIds()).containsExactly(E1);
        assertThat(rows.get(2).evidenceIds()).isEmpty();
        assertThat(rows.get(2).note()).isEqualTo("No spreadsheet evidence.");
    }

    @Test
    void redactsUnsafeCitationsAndUnsupportedSupport() {
        UUID r4 = UUID.fromString("00000000-0000-0000-0000-000000000004");
        UUID r5 = UUID.fromString("00000000-0000-0000-0000-000000000005");
        UUID foreign = UUID.fromString("90000000-0000-0000-0000-000000000009");
        FitSource source = new FitSource(
                List.of(new FitSource.Requirement(R1, "a"), new FitSource.Requirement(R2, "b"),
                        new FitSource.Requirement(R3, "c"), new FitSource.Requirement(r4, "d"),
                        new FitSource.Requirement(r5, "e")),
                source().evidence());

        List<MatchDtos.FitMappingView> rows = FitMappingValidator.validate(source, new FitDraft(List.of(
                new FitDraft.Mapping(R1, "direct", List.of(), "Empty citation."),
                new FitDraft.Mapping(R2, "transferable", List.of(E1, foreign), "Mixed citation."),
                new FitDraft.Mapping(R3, "none", List.of(E1), "Contradictory citation."),
                new FitDraft.Mapping(r4, "maybe", List.of(), "Bad support."),
                new FitDraft.Mapping(r5, "direct", List.of(E2), "Valid sibling."))));

        for (MatchDtos.FitMappingView row : rows.subList(0, 4)) {
            assertThat(row.support()).isEqualTo("unable_to_assess");
            assertThat(row.evidenceIds()).isEmpty();
            assertThat(row.note()).isNull();
            assertThat(row.reasonCode()).startsWith("FIT_");
        }
        assertThat(rows.get(0).reasonCode()).isEqualTo("FIT_CITATION_INVALID");
        assertThat(rows.get(1).reasonCode()).isEqualTo("FIT_CITATION_INVALID");
        assertThat(rows.get(2).reasonCode()).isEqualTo("FIT_CITATION_INVALID");
        assertThat(rows.get(3).reasonCode()).isEqualTo("FIT_SUPPORT_INVALID");
        assertThat(rows.get(4).support()).isEqualTo("direct");
        assertThat(rows.get(4).evidenceIds()).containsExactly(E2);
    }

    @Test
    void handlesMissingDuplicateAndExtraRequirementRows() {
        UUID r4 = UUID.fromString("00000000-0000-0000-0000-000000000004");
        UUID foreign = UUID.fromString("90000000-0000-0000-0000-000000000009");
        FitSource source = new FitSource(
                List.of(new FitSource.Requirement(R1, "a"), new FitSource.Requirement(R2, "b"),
                        new FitSource.Requirement(R3, "c"), new FitSource.Requirement(r4, "d")),
                source().evidence());

        List<MatchDtos.FitMappingView> rows = FitMappingValidator.validate(source, new FitDraft(List.of(
                new FitDraft.Mapping(R1, "direct", List.of(E1), "First."),
                new FitDraft.Mapping(R1, "transferable", List.of(E2), "Duplicate."),
                new FitDraft.Mapping(R3, "none", List.of(), "Valid."),
                new FitDraft.Mapping(foreign, "direct", List.of(E1), "Extra."))));

        assertThat(rows).hasSize(4);
        assertThat(rows).extracting(MatchDtos.FitMappingView::requirementId)
                .containsExactly(R1, R2, R3, r4);
        assertThat(rows.get(0).support()).isEqualTo("unable_to_assess");
        assertThat(rows.get(0).reasonCode()).isEqualTo("FIT_MAPPING_AMBIGUOUS");
        assertThat(rows.get(0).evidenceIds()).isEmpty();
        assertThat(rows.get(0).note()).isNull();
        assertThat(rows.get(1).support()).isEqualTo("unable_to_assess");
        assertThat(rows.get(1).reasonCode()).isEqualTo("FIT_MAPPING_MISSING");
        assertThat(rows.get(2).support()).isEqualTo("none");
        assertThat(rows.get(3).support()).isEqualTo("unable_to_assess");
        assertThat(rows.get(3).reasonCode()).isEqualTo("FIT_MAPPING_MISSING");
    }

    @Test
    void allowsOnlyVerifiedFactualMetricsFromTheCitedClaim() {
        FitSource source = new FitSource(
                List.of(new FitSource.Requirement(R1, "Grow sales"), new FitSource.Requirement(R2, "Report sales")),
                List.of(new FitSource.Claim(E1, "achievement", "Sales growth",
                                "Raised sales by 20% in one year."),
                        new FitSource.Claim(E2, "achievement", "Review",
                                "Overall fit score is 80%.")));
        List<MatchDtos.FitMappingView> rows = FitMappingValidator.validate(source, new FitDraft(List.of(
                new FitDraft.Mapping(R1, "direct", List.of(E1), "Raised sales by 20% in one year."),
                new FitDraft.Mapping(R2, "transferable", List.of(E2), "Overall fit score is 80%."))));
        assertThat(rows.get(0).support()).isEqualTo("direct");
        assertThat(rows.get(0).note()).isEqualTo("Raised sales by 20% in one year.");
        assertThat(rows.get(0).reasonCode()).isNull();
        assertThat(rows.get(1).support()).isEqualTo("unable_to_assess");
        assertThat(rows.get(1).note()).isNull();
        assertThat(rows.get(1).reasonCode()).isEqualTo("FIT_NOTE_INVALID");

        List<MatchDtos.FitMappingView> rejected = FitMappingValidator.validate(source, new FitDraft(List.of(
                new FitDraft.Mapping(R1, "direct", List.of(E2), "Raised sales by 20% in one year."),
                new FitDraft.Mapping(R2, "none", List.of(), "Overall fit score is 80%."))));
        assertThat(rejected.get(0).support()).isEqualTo("unable_to_assess");
        assertThat(rejected.get(0).reasonCode()).isEqualTo("FIT_NOTE_INVALID");
        assertThat(rejected.get(1).support()).isEqualTo("unable_to_assess");
        assertThat(rejected.get(1).reasonCode()).isEqualTo("FIT_NOTE_INVALID");

        List<MatchDtos.FitMappingView> tooThinOrChanged = FitMappingValidator.validate(source, new FitDraft(List.of(
                new FitDraft.Mapping(R1, "direct", List.of(E1), "20%"),
                new FitDraft.Mapping(R2, "direct", List.of(E1), "Raised sales by 20 percent."))));
        assertThat(tooThinOrChanged.get(0).reasonCode()).isEqualTo("FIT_NOTE_INVALID");
        assertThat(tooThinOrChanged.get(1).reasonCode()).isEqualTo("FIT_NOTE_INVALID");
    }

    @Test
    void rejectsBlankOversizedAndScoringNotes() {
        UUID r4 = UUID.fromString("00000000-0000-0000-0000-000000000004");
        FitSource source = new FitSource(
                List.of(new FitSource.Requirement(R1, "a"), new FitSource.Requirement(R2, "b"),
                        new FitSource.Requirement(R3, "c"), new FitSource.Requirement(r4, "d")),
                source().evidence());

        List<MatchDtos.FitMappingView> rows = FitMappingValidator.validate(source, new FitDraft(List.of(
                new FitDraft.Mapping(R1, "direct", List.of(E1), "   "),
                new FitDraft.Mapping(R2, "direct", List.of(E1), "x".repeat(501)),
                new FitDraft.Mapping(R3, "transferable", List.of(E2), "Overall fit score is 80%."),
                new FitDraft.Mapping(r4, "direct", List.of(E1), "x".repeat(500)))));

        for (int i = 0; i < 3; i++) {
            assertThat(rows.get(i).support()).isEqualTo("unable_to_assess");
            assertThat(rows.get(i).evidenceIds()).isEmpty();
            assertThat(rows.get(i).note()).isNull();
            assertThat(rows.get(i).reasonCode()).isEqualTo("FIT_NOTE_INVALID");
        }
        assertThat(rows.get(3).support()).isEqualTo("direct");
        assertThat(rows.get(3).note()).hasSize(500);
    }
}
