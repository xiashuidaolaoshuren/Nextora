package com.nextora.workspace.profile;

import com.nextora.workspace.common.api.FieldError;
import com.nextora.workspace.common.api.JsonOptional;
import com.nextora.workspace.common.api.ValidationFailure;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

final class ProfileFieldValidator {

    static final Set<String> WORK_PERMISSIONS = Set.of("yes", "yes_with_restrictions", "no");
    static final Set<String> DESIRED_LEVELS = Set.of("entry", "junior", "mid", "senior", "lead");
    static final Set<String> DEGREE_LEVELS = Set.of("associate", "bachelor", "master", "doctorate");
    static final Set<String> GRADUATION_STATUSES = Set.of("completed", "expected");
    static final Set<String> LANGUAGE_LEVELS = Set.of("none", "basic", "conversational", "proficient", "fluent");
    static final Set<String> WORK_MODES = Set.of("onsite", "hybrid", "remote");
    static final Set<String> EMPLOYMENT_TYPES =
            Set.of("full_time", "part_time", "contract", "temporary", "internship");

    private ProfileFieldValidator() {}

    static void validate(PatchProfileRequest request) {
        List<FieldError> errors = new ArrayList<>();
        checkEnum("workPermission", request.workPermission(), WORK_PERMISSIONS, errors);
        checkEnum("desiredLevel", request.desiredLevel(), DESIRED_LEVELS, errors);
        checkMinimum("fullTimeExperienceMonths", request.fullTimeExperienceMonths(), 0, errors);
        checkMinimum("salaryFloorHkdMonthly", request.salaryFloorHkdMonthly(), 1, errors);
        checkDate("permissionValidUntil", request.permissionValidUntil(), errors);
        checkGraduationDates(request.graduationDates(), errors);
        checkLanguages(request.languages(), errors);
        checkTextList("preferredDistricts", request.preferredDistricts(), errors);
        checkEnumList("workModes", request.workModes(), WORK_MODES, errors);
        checkEnumList("preferredEmploymentTypes", request.preferredEmploymentTypes(), EMPLOYMENT_TYPES, errors);
        checkTextList("targetRoles", request.targetRoles(), errors);
        if (!errors.isEmpty()) {
            throw new ValidationFailure(errors);
        }
    }

    private static void checkGraduationDates(
            JsonOptional<List<PatchProfileRequest.GraduationDateInput>> opt, List<FieldError> errors) {
        if (!opt.isDefined() || opt.value() == null) {
            return;
        }
        List<PatchProfileRequest.GraduationDateInput> entries = opt.value();
        for (int i = 0; i < entries.size(); i++) {
            var e = entries.get(i);
            String prefix = "graduationDates[" + i + "]";
            checkRequiredEnum(prefix + ".degreeLevel", e.degreeLevel(), DEGREE_LEVELS, errors);
            checkRequiredEnum(prefix + ".status", e.status(), GRADUATION_STATUSES, errors);
            boolean yearOk = e.year() != null && e.year() >= 1900 && e.year() <= 2100;
            boolean monthOk = e.month() != null && e.month() >= 1 && e.month() <= 12;
            if (!yearOk) {
                errors.add(new FieldError(prefix + ".year", "INVALID_DATE"));
            }
            if (!monthOk) {
                errors.add(new FieldError(prefix + ".month", "INVALID_DATE"));
            }
            if (e.day() != null && yearOk && monthOk) {
                try {
                    LocalDate.of(e.year(), e.month(), e.day());
                } catch (DateTimeException ex) {
                    errors.add(new FieldError(prefix + ".day", "INVALID_DATE"));
                }
            }
        }
    }

    private static void checkLanguages(
            JsonOptional<List<PatchProfileRequest.LanguageAbilityInput>> opt, List<FieldError> errors) {
        if (!opt.isDefined() || opt.value() == null) {
            return;
        }
        List<PatchProfileRequest.LanguageAbilityInput> entries = opt.value();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < entries.size(); i++) {
            var e = entries.get(i);
            String prefix = "languages[" + i + "]";
            if (e.language() == null || e.language().isBlank()) {
                errors.add(new FieldError(prefix + ".language", "BLANK"));
            } else if (!seen.add(e.language().trim().toLowerCase(Locale.ROOT))) {
                errors.add(new FieldError(prefix + ".language", "DUPLICATE"));
            }
            checkRequiredEnum(prefix + ".level", e.level(), LANGUAGE_LEVELS, errors);
        }
    }

    private static void checkTextList(String field, JsonOptional<List<String>> opt, List<FieldError> errors) {
        if (!opt.isDefined() || opt.value() == null) {
            return;
        }
        List<String> values = opt.value();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < values.size(); i++) {
            String value = values.get(i);
            if (value == null || value.isBlank()) {
                errors.add(new FieldError(field + "[" + i + "]", "BLANK"));
            } else if (!seen.add(value.trim().toLowerCase(Locale.ROOT))) {
                errors.add(new FieldError(field + "[" + i + "]", "DUPLICATE"));
            }
        }
    }

    private static void checkEnumList(
            String field, JsonOptional<List<String>> opt, Set<String> allowed, List<FieldError> errors) {
        if (!opt.isDefined() || opt.value() == null) {
            return;
        }
        List<String> values = opt.value();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < values.size(); i++) {
            String value = values.get(i);
            if (value == null || !allowed.contains(value)) {
                errors.add(new FieldError(field + "[" + i + "]", "UNSUPPORTED_VALUE"));
                continue;
            }
            if (!seen.add(value)) {
                errors.add(new FieldError(field + "[" + i + "]", "DUPLICATE"));
            }
        }
    }

    private static void checkDate(String field, JsonOptional<String> opt, List<FieldError> errors) {
        if (!opt.isDefined() || opt.value() == null) {
            return;
        }
        try {
            LocalDate.parse(opt.value());
        } catch (DateTimeParseException ex) {
            errors.add(new FieldError(field, "INVALID_DATE"));
        }
    }

    private static void checkEnum(
            String field, JsonOptional<String> opt, Set<String> allowed, List<FieldError> errors) {
        if (!opt.isDefined() || opt.value() == null) {
            return;
        }
        if (!allowed.contains(opt.value())) {
            errors.add(new FieldError(field, "UNSUPPORTED_VALUE"));
        }
    }

    private static void checkRequiredEnum(String field, String value, Set<String> allowed, List<FieldError> errors) {
        if (value == null || !allowed.contains(value)) {
            errors.add(new FieldError(field, "UNSUPPORTED_VALUE"));
        }
    }

    private static void checkMinimum(
            String field, JsonOptional<Integer> opt, int min, List<FieldError> errors) {
        if (!opt.isDefined() || opt.value() == null) {
            return;
        }
        if (opt.value() < min) {
            errors.add(new FieldError(field, "LESS_THAN_MIN"));
        }
    }
}
