package com.nextora.workspace.job;

import com.nextora.workspace.common.api.JsonOptional;

import java.util.List;
import java.util.UUID;

public record PatchJobRequest(
        JsonOptional<PatchJobFields> fields,
        JsonOptional<List<CreateJobRequest.LanguageRequirementInput>> languageRequirements,
        JsonOptional<List<CreateJobRequest.WorkRightsRestrictionInput>> workRightsRestrictions,
        JsonOptional<List<CreateJobRequest.GraduationConditionInput>> graduationConditions,
        JsonOptional<List<CreateJobRequest.ExperienceCapInput>> experienceCaps,
        JsonOptional<List<PatchJobRequirementInput>> requirements,
        JsonOptional<List<UUID>> dismissReviewIds) {

    public record PatchJobRequirementInput(UUID id, String text, String priority) {}

    public PatchJobRequest {
        if (fields == null) fields = JsonOptional.absent();
        if (languageRequirements == null) languageRequirements = JsonOptional.absent();
        if (workRightsRestrictions == null) workRightsRestrictions = JsonOptional.absent();
        if (graduationConditions == null) graduationConditions = JsonOptional.absent();
        if (experienceCaps == null) experienceCaps = JsonOptional.absent();
        if (requirements == null) requirements = JsonOptional.absent();
        if (dismissReviewIds == null) dismissReviewIds = JsonOptional.absent();
    }
}
