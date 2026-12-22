package com.nextora.workspace.job;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class JobDtos {

    private JobDtos() {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record JobSummary(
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
            Instant updatedAt) {}

    public record Job(
            UUID id,
            String rawText,
            String sourceUrl,
            String sanitizedText,
            String status,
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
            Map<String, String> fieldOrigins,
            List<JobReviewView> reviews,
            List<String> legacyAmbiguousFields,
            long requirementsRevision,
            List<SanitizationNoticeView> sanitizations,
            List<LanguageRequirementView> languageRequirements,
            List<WorkRightsRestrictionView> workRightsRestrictions,
            List<GraduationConditionView> graduationConditions,
            List<ExperienceCapView> experienceCaps,
            List<JobRequirementView> requirements,
            Instant createdAt,
            Instant updatedAt) {}

    public record SanitizationNoticeView(int start, int end, String reason) {}

    public record SourceSpanView(int start, int end) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record JobReviewView(
            String field,
            String origin,
            String reviewState,
            String quoteStatus,
            String quote,
            SourceSpanView span,
            String reasonCode,
            UUID itemId,
            Object proposal) {}

    public record JobExtractionRequest(UUID actionId, String confirmationToken) {}

    public record JobExtractionResult(UUID callId, String disposition, boolean replayed, Job job) {}

    public record LanguageRequirementView(
            UUID id, String language, String level, String quotedSentence, String origin) {}

    public record WorkRightsRestrictionView(
            UUID id, String kind, String timing, String quotedSentence, String origin) {}

    public record GraduationConditionView(
            UUID id,
            boolean acceptsExpected,
            String windowKind,
            Integer relativeMonths,
            Integer cohortYear,
            String dateFrom,
            String dateTo,
            String degreeLevel,
            String referenceDate,
            String referenceEvent,
            String quotedSentence,
            String origin) {}

    public record ExperienceCapView(UUID id, int maxMonths, String scope, String quotedSentence, String origin) {}

    public record JobRequirementView(UUID id, String text, String priority, String origin) {}

    public record CreateJobResult(Job job, List<JobSummary> possibleDuplicates) {}

    public record DuplicateCheckRequest(String rawText) {}

    public record DuplicateCheckResponse(List<JobSummary> duplicates) {}

    public record RequirementsSnapshot(long revision, List<JobRequirementView> requirements) {}

    public record JobAssessmentSnapshot(
            JobSummary summary,
            String rawText,
            List<LanguageRequirementView> languageRequirements,
            List<WorkRightsRestrictionView> workRightsRestrictions,
            List<GraduationConditionView> graduationConditions,
            List<ExperienceCapView> experienceCaps,
            List<JobReviewView> reviews,
            long requirementsRevision,
            boolean hasRequirements) {}
}
