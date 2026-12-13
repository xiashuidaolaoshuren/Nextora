package com.nextora.workspace.llm;

import java.util.List;
import java.util.UUID;

/** Callers must build this projection from Job Requirements and Confirmed Evidence. */
public record FitSource(List<Requirement> requirements, List<Claim> evidence) {
    public FitSource {
        requirements = List.copyOf(requirements);
        evidence = List.copyOf(evidence);
    }

    public record Requirement(UUID id, String text) {
        @Override public String toString() { return "Requirement[redacted]"; }
    }
    public record Claim(UUID id, String kind, String title, String description) {
        @Override public String toString() { return "Claim[redacted]"; }
    }
}
