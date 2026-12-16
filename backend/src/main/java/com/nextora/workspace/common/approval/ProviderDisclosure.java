package com.nextora.workspace.common.approval;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Server-owned disclosure for optional provider tasks. Callers cannot widen it. */
public class ProviderDisclosure {

    public static final int VERSION = 1;
    public static final String DEFAULT_MODEL = "claude-opus-5-5";

    private static final Map<String, List<String>> CATEGORIES = Map.of(
            "extract_job", List.of("sanitized_job_text"),
            "suggest_evidence", List.of("extracted_cv_text"),
            "map_requirements", List.of("job_requirements", "confirmed_evidence"));

    private final String provider;
    private final String model;
    private final boolean available;

    public ProviderDisclosure(String provider, String model, boolean available) {
        this.provider = provider;
        this.model = model;
        this.available = available;
    }

    public boolean available() {
        return available;
    }

    public String provider() {
        return provider;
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

    public String providerTaskFingerprint(String purpose, UUID resourceId, UUID actionId, long epoch) {
        return IntentFingerprint.providerTask(
                purpose, resourceId, actionId, epoch, provider, model, VERSION, categories(purpose));
    }
}
