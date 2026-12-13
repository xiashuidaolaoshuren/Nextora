package com.nextora.workspace.common.approval;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/** Server-owned disclosure for optional provider tasks. Callers cannot widen it. */
@Component
public class ProviderDisclosure {

    public static final String PROVIDER = "Anthropic";
    public static final int VERSION = 1;
    public static final String DEFAULT_MODEL = "claude-opus-5-5";

    private static final Map<String, List<String>> CATEGORIES = Map.of(
            "extract_job", List.of("sanitized_job_text"),
            "suggest_evidence", List.of("extracted_cv_text"),
            "map_requirements", List.of("job_requirements", "confirmed_evidence"));

    private final String apiKey;
    private final String model;

    public ProviderDisclosure(
            @Value("${ANTHROPIC_API_KEY:}") String apiKey,
            @Value("${ANTHROPIC_MODEL:claude-opus-5-5}") String model) {
        this.apiKey = apiKey;
        this.model = model == null || model.isBlank() ? DEFAULT_MODEL : model;
    }

    public boolean available() {
        return apiKey != null && !apiKey.isBlank();
    }

    public String model() {
        return model;
    }

    public boolean isTask(String purpose) {
        return CATEGORIES.containsKey(purpose);
    }

    public List<String> categories(String purpose) {
        return CATEGORIES.get(purpose);
    }
}
