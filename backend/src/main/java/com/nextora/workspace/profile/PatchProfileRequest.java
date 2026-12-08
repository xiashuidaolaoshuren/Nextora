package com.nextora.workspace.profile;

import com.nextora.workspace.common.api.JsonOptional;

import java.util.List;

record PatchProfileRequest(
        JsonOptional<Boolean> hongKongPermanentResident,
        JsonOptional<String> workPermission,
        JsonOptional<Boolean> sponsorshipToStart,
        JsonOptional<String> visaStatus,
        JsonOptional<String> permissionValidUntil,
        JsonOptional<String> restrictionNotes,
        JsonOptional<List<GraduationDateInput>> graduationDates,
        JsonOptional<Integer> fullTimeExperienceMonths,
        JsonOptional<List<LanguageAbilityInput>> languages,
        JsonOptional<List<String>> preferredDistricts,
        JsonOptional<List<String>> workModes,
        JsonOptional<List<String>> preferredEmploymentTypes,
        JsonOptional<List<String>> targetRoles,
        JsonOptional<Integer> salaryFloorHkdMonthly,
        JsonOptional<String> desiredLevel) {

    PatchProfileRequest {
        hongKongPermanentResident = orAbsent(hongKongPermanentResident);
        workPermission = orAbsent(workPermission);
        sponsorshipToStart = orAbsent(sponsorshipToStart);
        visaStatus = orAbsent(visaStatus);
        permissionValidUntil = orAbsent(permissionValidUntil);
        restrictionNotes = orAbsent(restrictionNotes);
        graduationDates = orAbsent(graduationDates);
        fullTimeExperienceMonths = orAbsent(fullTimeExperienceMonths);
        languages = orAbsent(languages);
        preferredDistricts = orAbsent(preferredDistricts);
        workModes = orAbsent(workModes);
        preferredEmploymentTypes = orAbsent(preferredEmploymentTypes);
        targetRoles = orAbsent(targetRoles);
        salaryFloorHkdMonthly = orAbsent(salaryFloorHkdMonthly);
        desiredLevel = orAbsent(desiredLevel);
    }

    record GraduationDateInput(String degreeLevel, String status, Integer year, Integer month, Integer day) {}

    record LanguageAbilityInput(String language, String level) {}

    private static <T> JsonOptional<T> orAbsent(JsonOptional<T> opt) {
        return opt != null ? opt : JsonOptional.absent();
    }
}
