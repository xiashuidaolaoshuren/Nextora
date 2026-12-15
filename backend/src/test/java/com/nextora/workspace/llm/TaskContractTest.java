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
}
