package com.nextora.workspace.llm;

import java.time.Instant;
import java.util.UUID;

/** Portable attempt metadata. No provider bodies, confirmation data, or internal storage paths. */
public record LlmCallLog(UUID id, String purpose, String provider, String model, int attemptOrdinal,
                         String promptTemplateVersion, Integer inputTokens, Integer outputTokens,
                         long latencyMs, String outcome, String errorKind, Instant startedAt) {}
