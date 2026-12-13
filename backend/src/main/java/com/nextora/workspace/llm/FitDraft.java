package com.nextora.workspace.llm;

import java.util.List;
import java.util.UUID;

/** Candidate support proposals; callers must verify the cited IDs against the admitted snapshot. */
public record FitDraft(List<Mapping> mappings) {
    public record Mapping(UUID requirementId, String support, List<UUID> evidenceIds, String note) {
        @Override public String toString() { return "Mapping[redacted]"; }
    }
}
