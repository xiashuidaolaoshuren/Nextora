package com.nextora.workspace.job;

import java.util.List;

public record CreateJobRequest(
        String rawText,
        String sourceUrl,
        JobFields fields,
        List<LanguageRequirementInput> languageRequirements,
        List<WorkRightsRestrictionInput> workRightsRestrictions,
        List<GraduationConditionInput> graduationConditions,
        List<ExperienceCapInput> experienceCaps,
        List<JobRequirementInput> requirements) {

    public record LanguageRequirementInput(String language, String level, String quotedSentence) {}

    public record WorkRightsRestrictionInput(String kind, String timing, String quotedSentence) {}

    public record GraduationConditionInput(
            Boolean acceptsExpected,
            String windowKind,
            Integer relativeMonths,
            Integer cohortYear,
            String dateFrom,
            String dateTo,
            String degreeLevel,
            String referenceDate,
            String referenceEvent,
            String quotedSentence) {}

    public record ExperienceCapInput(Integer maxMonths, String scope, String quotedSentence) {}

    public record JobRequirementInput(String text, String priority) {}
}
