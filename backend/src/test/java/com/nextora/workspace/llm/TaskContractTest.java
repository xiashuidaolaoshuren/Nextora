package com.nextora.workspace.llm;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TaskContractTest {
    private final TaskTemplates templates = new TaskTemplates();

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"mappings\":[],\"score\":90}", "{}", "{\"mappings\":null}",
            "{\"mappings\":[]} {\"mappings\":[]}", "{\"mappings\":[],\"mappings\":[]}",
            "{\"mappings\":[{\"requirementId\":\"b901de4e-78c7-4d40-8a0e-fc0f75f7b73a\",\"support\":\"maybe\",\"evidenceIds\":[],\"note\":\"note\"}]}",
            "{\"mappings\":[{\"requirementId\":\"b901de4e-78c7-4d40-8a0e-fc0f75f7b73a\",\"support\":\"none\",\"evidenceIds\":[],\"note\":42}]}"
    })
    void rejectsNonconformingReply(String body) {
        assertThatThrownBy(() -> templates.decode("map_requirements", body, FitDraft.class))
                .isInstanceOf(TaskTemplates.InvalidReply.class).hasNoCause();
    }

    @Test
    void suggestionsCannotAssignReviewState() {
        assertThatThrownBy(() -> templates.decode("suggest_evidence", """
                        {"items":[{"kind":"project","title":"Title","description":"Description", "organization":null,
                        "startDate":null,"endDate":null,"status":"confirmed"}]}
                        """, SuggestionDraft.class))
                .isInstanceOf(TaskTemplates.InvalidReply.class);
    }

    @Test
    void taskDiagnosticsDoNotExposeContentOrGrants() {
        String sentinel = "PRIVATE-DIAGNOSTIC-SENTINEL";
        var action = new TaskAction(java.util.UUID.randomUUID(), java.util.UUID.randomUUID(), sentinel, sentinel);
        var source = new ExtractionSource(sentinel);
        var reply = new TaskProvider.ProviderReply(sentinel, 1, 2);
        var proposal = new SuggestionDraft.Item("project", sentinel, sentinel, null, null, null);
        var quote = new ExtractionDraft.Quoted<>(sentinel, sentinel);
        var evidence = new FitSource.Claim(java.util.UUID.randomUUID(), "project", sentinel, sentinel);
        assertThat(java.util.List.of(action, source, new SuggestionSource(sentinel), reply, proposal, quote, evidence).toString())
                .doesNotContain(sentinel);
    }

    @Test
    void validEmptyMappingIsStructurallyUsable() {
        assertThat(templates.decode("map_requirements", "{\"mappings\":[]}", FitDraft.class).mappings()).isEmpty();
    }

    private static String quoted(String value) {
        return value == null ? "null" : "{\"value\":\"" + value + "\",\"quote\":\"source quote\"}";
    }

    private static String extraction(String posterType, String workMode, String deadline,
                                     String employmentType, String experienceLevel) {
        return """
                {"title":null,"hiringCompany":null,"posterName":null,"posterType":%s,
                 "district":null,"workMode":%s,"salaryMinHkdMonthly":null,"salaryMaxHkdMonthly":null,
                 "deadline":%s,"employmentType":%s,"experienceLevel":%s,"conditions":[],"requirements":[]}
                """.formatted(quoted(posterType), quoted(workMode), quoted(deadline),
                quoted(employmentType), quoted(experienceLevel));
    }

    @ParameterizedTest
    @ValueSource(strings = {"recruiter", "employer", "unknown"})
    void extractionSchemaAcceptsCanonicalPosterTypes(String code) {
        var draft = templates.decode("extract_job", extraction(code, "hybrid", "2027-01-15", "full_time", "entry"),
                ExtractionDraft.class);
        assertThat(draft.posterType()).isEqualTo(new ExtractionDraft.Quoted<>(code, "source quote"));
    }

    @Test
    void extractionSchemaAcceptsCanonicalCodesAndIsoDates() {
        var draft = templates.decode("extract_job",
                extraction("recruiter", "hybrid", "2027-01-15", "full_time", "entry"), ExtractionDraft.class);
        assertThat(draft.posterType().value()).isEqualTo("recruiter");
        assertThat(draft.workMode().value()).isEqualTo("hybrid");
        assertThat(draft.deadline().value()).isEqualTo("2027-01-15");
        assertThat(draft.employmentType().value()).isEqualTo("full_time");
        assertThat(draft.experienceLevel().value()).isEqualTo("entry");
        for (String workMode : new String[]{"onsite", "remote"}) {
            assertThat(templates.decode("extract_job", extraction(null, workMode, null, null, null),
                    ExtractionDraft.class).workMode().value()).isEqualTo(workMode);
        }
        for (String type : new String[]{"part_time", "contract", "temporary", "internship"}) {
            assertThat(templates.decode("extract_job", extraction(null, null, null, type, null),
                    ExtractionDraft.class).employmentType().value()).isEqualTo(type);
        }
        for (String level : new String[]{"junior", "mid", "senior", "lead"}) {
            assertThat(templates.decode("extract_job", extraction(null, null, null, null, level),
                    ExtractionDraft.class).experienceLevel().value()).isEqualTo(level);
        }
        assertThat(templates.decode("extract_job", extraction(null, null, null, null, null),
                ExtractionDraft.class).experienceLevel()).isNull();
    }

    @Test
    void extractionSchemaRejectsFreeTextLabelsForClosedCodes() {
        assertThatThrownBy(() -> templates.decode("extract_job",
                extraction("Recruitment agency", null, null, null, null), ExtractionDraft.class))
                .isInstanceOf(TaskTemplates.InvalidReply.class);
        assertThatThrownBy(() -> templates.decode("extract_job",
                extraction(null, "Hybrid", null, null, null), ExtractionDraft.class))
                .isInstanceOf(TaskTemplates.InvalidReply.class);
        assertThatThrownBy(() -> templates.decode("extract_job",
                extraction(null, null, null, "Full-time", null), ExtractionDraft.class))
                .isInstanceOf(TaskTemplates.InvalidReply.class);
        assertThatThrownBy(() -> templates.decode("extract_job",
                extraction(null, null, null, null, "Graduate"), ExtractionDraft.class))
                .isInstanceOf(TaskTemplates.InvalidReply.class);
    }
}
