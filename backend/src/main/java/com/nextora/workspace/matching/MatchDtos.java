package com.nextora.workspace.matching;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class MatchDtos {

    private MatchDtos() {}

    public static final String RULES_VERSION = "v1";

    public record MatchView(
            UUID jobId,
            String rulesVersion,
            Instant assessedAt,
            LocalDate assessmentDate,
            List<EligibilityCheckView> eligibility,
            List<PreferenceComparisonView> preferences) {}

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
            EligibilitySummaryView eligibilitySummary) {}
}
