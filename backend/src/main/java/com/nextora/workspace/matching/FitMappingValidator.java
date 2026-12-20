package com.nextora.workspace.matching;

import com.nextora.workspace.llm.FitDraft;
import com.nextora.workspace.llm.FitSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.nextora.workspace.matching.MatchDtos.FitMappingView;

public final class FitMappingValidator {

    private static final Pattern AGGREGATE_JUDGMENT = Pattern.compile(
            "(?i)(\\b(?:fit\\s+)?score\\b|\\b(?:fit|overall|aggregate|support)\\s+band\\b|"
                    + "\\bpercentage\\b|\\bpercent\\b|\\d\\s*%)");

    private FitMappingValidator() {}

    public static List<FitMappingView> validate(FitSource source, FitDraft draft) {
        Map<UUID, List<FitDraft.Mapping>> byRequirement = draft.mappings().stream()
                .collect(Collectors.groupingBy(FitDraft.Mapping::requirementId));
        List<FitMappingView> rows = new ArrayList<>();
        for (FitSource.Requirement requirement : source.requirements()) {
            List<FitDraft.Mapping> matches = byRequirement.getOrDefault(requirement.id(), List.of());
            if (matches.isEmpty()) {
                rows.add(new FitMappingView(requirement.id(), "unable_to_assess", List.of(), null,
                        "FIT_MAPPING_MISSING"));
                continue;
            }
            if (matches.size() > 1) {
                rows.add(new FitMappingView(requirement.id(), "unable_to_assess", List.of(), null,
                        "FIT_MAPPING_AMBIGUOUS"));
                continue;
            }
            FitDraft.Mapping mapping = matches.getFirst();
            if (!List.of("direct", "transferable", "none").contains(mapping.support())) {
                rows.add(new FitMappingView(requirement.id(), "unable_to_assess", List.of(), null,
                        "FIT_SUPPORT_INVALID"));
                continue;
            }
            if ("none".equals(mapping.support())) {
                rows.add(mapping.evidenceIds().isEmpty()
                        ? validated(requirement.id(), "none", List.of(), mapping.note())
                        : invalid(requirement.id(), "FIT_CITATION_INVALID"));
                continue;
            }
            if (mapping.evidenceIds().isEmpty()
                    || !source.evidence().stream().map(FitSource.Claim::id).toList().containsAll(mapping.evidenceIds())) {
                rows.add(invalid(requirement.id(), "FIT_CITATION_INVALID"));
                continue;
            }
            rows.add(validated(requirement.id(), mapping.support(), mapping.evidenceIds(), mapping.note()));
        }
        return List.copyOf(rows);
    }

    private static FitMappingView validated(UUID requirementId, String support, List<UUID> evidenceIds, String note) {
        String trimmed = note == null ? null : note.trim();
        if (trimmed == null || trimmed.isEmpty() || trimmed.length() > 500
                || AGGREGATE_JUDGMENT.matcher(trimmed).find()) {
            return invalid(requirementId, "FIT_NOTE_INVALID");
        }
        return new FitMappingView(requirementId, support, evidenceIds, trimmed, null);
    }

    private static FitMappingView invalid(UUID requirementId, String reasonCode) {
        return new FitMappingView(requirementId, "unable_to_assess", List.of(), null, reasonCode);
    }
}
