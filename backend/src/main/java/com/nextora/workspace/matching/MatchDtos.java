package com.nextora.workspace.matching;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class MatchDtos {

    private MatchDtos() {}

    public static final String RULES_VERSION = "v2";

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record EvidenceFitRefreshResult(UUID callId, String disposition, boolean replayed, FitView fit) {}

    public record FitInputRevision(long jobRequirementsRevision, long confirmedEvidenceRevision) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record FitView(
            String state,
            String reasonCode,
            boolean refreshing,
            FitInputRevision inputRevision,
            long refreshSequence,
            Instant computedAt,
            List<FitMappingView> mappings,
            FitPreviousView previous) {
        public FitView {
            mappings = List.copyOf(mappings);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record FitSummaryView(String state) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record FitPreviousView(
            Instant computedAt,
            FitInputRevision inputRevision,
            long refreshSequence,
            List<FitMappingView> mappings) {
        public FitPreviousView {
            mappings = List.copyOf(mappings);
        }
    }

    public record MatchView(
            UUID jobId,
            String rulesVersion,
            Instant assessedAt,
            LocalDate assessmentDate,
            List<EligibilityCheckView> eligibility,
            List<PreferenceComparisonView> preferences,
            FitView fit) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record FitMappingView(
            UUID requirementId,
            String support,
            List<UUID> evidenceIds,
            String note,
            String reasonCode) {
        public FitMappingView {
            evidenceIds = List.copyOf(evidenceIds);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record EligibilityCheckView(
            String dimension,
            String status,
            String reasonCode,
            String profileField,
            UUID conditionId,
            String sourceOrigin,
            String quoteStatus,
            String basis,
            LocalDate referenceDate,
            String referenceEvent,
            Object jobValue,
            Object profileValue) {

        public static EligibilityCheckView missingCondition(String dimension) {
            return new EligibilityCheckView(
                    dimension,
                    "unknown",
                    "JOB_CONDITION_NOT_STATED",
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PreferenceComparisonView(
            String dimension,
            String status,
            String reasonCode,
            String profileField,
            Object jobValue,
            Object profileValue) {}

    public record EligibilitySummaryView(
            int conflictCount,
            int unknownCount,
            String rulesVersion,
            LocalDate assessmentDate) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record JobListEntry(
            UUID id,
            String title,
            String hiringCompany,
            String posterName,
            String posterType,
            String district,
            String workMode,
            Integer salaryMinHkdMonthly,
            Integer salaryMaxHkdMonthly,
            String deadline,
            String employmentType,
            String experienceLevel,
            String status,
            Instant createdAt,
            Instant updatedAt,
            EligibilitySummaryView eligibilitySummary,
            FitSummaryView fitSummary) {}
}
