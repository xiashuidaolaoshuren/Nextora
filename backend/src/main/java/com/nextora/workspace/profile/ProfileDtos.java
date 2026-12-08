package com.nextora.workspace.profile;

import java.time.Instant;
import java.util.List;

public final class ProfileDtos {

    private ProfileDtos() {}

    public record Profile(
            Boolean hongKongPermanentResident,
            String workPermission,
            Boolean sponsorshipToStart,
            String visaStatus,
            String permissionValidUntil,
            String restrictionNotes,
            List<GraduationDateView> graduationDates,
            Integer fullTimeExperienceMonths,
            List<LanguageAbilityView> languages,
            List<String> preferredDistricts,
            List<String> workModes,
            List<String> preferredEmploymentTypes,
            List<String> targetRoles,
            String desiredLevel,
            Integer salaryFloorHkdMonthly,
            Instant updatedAt) {}

    public record GraduationDateView(String degreeLevel, String status, int year, int month, Integer day) {}

    public record LanguageAbilityView(String language, String level) {}
}
