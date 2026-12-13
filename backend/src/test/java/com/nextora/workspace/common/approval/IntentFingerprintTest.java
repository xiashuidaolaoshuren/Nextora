package com.nextora.workspace.common.approval;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class IntentFingerprintTest {

    @Test
    void providerDisclosureIsBoundIntoTheFingerprint() {
        UUID resourceId = UUID.fromString("00000000-0000-4000-8000-000000000010");
        UUID actionId = UUID.fromString("00000000-0000-4000-8000-000000000011");
        String exact = IntentFingerprint.providerTask(
                "extract_job",
                resourceId,
                actionId,
                1L,
                "Anthropic",
                "claude-opus-5-5",
                1,
                List.of("sanitized_job_text"));

        assertThat(exact).isEqualTo(IntentFingerprint.providerTask(
                "extract_job", resourceId, actionId, 1L, "Anthropic", "claude-opus-5-5", 1,
                List.of("sanitized_job_text")));
        assertThat(exact).isNotEqualTo(IntentFingerprint.providerTask(
                "extract_job", resourceId, actionId, 1L, "Anthropic", "claude-opus-5-5", 1,
                List.of("profile")));
        assertThat(exact).isNotEqualTo(IntentFingerprint.jobRemove(resourceId, actionId));
    }
}
