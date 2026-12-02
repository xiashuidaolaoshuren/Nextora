package com.nextora.workspace.job;

import com.nextora.workspace.common.api.FieldError;
import com.nextora.workspace.common.api.JsonOptional;
import com.nextora.workspace.common.api.ValidationFailure;

import java.net.URI;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

final class JobFieldValidator {

    private static final Set<String> POSTER_TYPES = Set.of("employer", "recruiter", "unknown");
    private static final Set<String> WORK_MODES = Set.of("onsite", "hybrid", "remote");
    private static final Set<String> EMPLOYMENT_TYPES =
            Set.of("full_time", "part_time", "contract", "temporary", "internship");
    private static final Set<String> EXPERIENCE_LEVELS = Set.of("entry", "junior", "mid", "senior", "lead");
    private static final Set<String> LANGUAGE_LEVELS = Set.of("basic", "conversational", "proficient", "fluent");
    private static final Set<String> WORK_RIGHTS_KINDS = Set.of(
            "permanent_residency",
            "work_permission",
            "sponsorship_to_start",
            "no_sponsorship_now_or_future");
    private static final Set<String> GRADUATION_WINDOW_KINDS = Set.of("relative", "cohort", "date_range");
    private static final Set<String> DEGREE_LEVELS = Set.of("associate", "bachelor", "master", "doctorate");
    private static final Set<String> PRIORITIES = Set.of("must_have", "nice_to_have");

    private JobFieldValidator() {}

    static void validateCreate(CreateJobRequest request) {
        List<FieldError> errors = new ArrayList<>();
        if (request.rawText() != null && request.rawText().isBlank()) {
            errors.add(new FieldError("rawText", "BLANK"));
        }
        if (request.sourceUrl() != null && !request.sourceUrl().isBlank()) {
            validateHttpUrl("sourceUrl", request.sourceUrl(), errors);
        }
        if (request.fields() != null) {
            validateFieldsCreate(request.fields(), errors);
        }
        validateListsOnCreate(request, errors);
        failIfAny(errors);
    }

    static void validateDuplicateCheck(String rawText) {
        List<FieldError> errors = new ArrayList<>();
        if (rawText == null || rawText.isBlank()) {
            errors.add(new FieldError("rawText", "BLANK"));
        }
        failIfAny(errors);
    }

    static void validatePatch(PatchJobRequest request, JobFields current) {
        List<FieldError> errors = new ArrayList<>();
        if (request.fields().isDefined() && request.fields().value() != null) {
            PatchJobFields p = request.fields().value();
            checkOptionalEnum("fields.posterType", p.posterType(), POSTER_TYPES, errors);
            checkOptionalEnum("fields.workMode", p.workMode(), WORK_MODES, errors);
            checkOptionalEnum("fields.employmentType", p.employmentType(), EMPLOYMENT_TYPES, errors);
            checkOptionalEnum("fields.experienceLevel", p.experienceLevel(), EXPERIENCE_LEVELS, errors);
        }
        Integer min = mergeOptionalInt(
                current != null ? current.salaryMinHkdMonthly() : null,
                request.fields().isDefined() && request.fields().value() != null
                        ? request.fields().value().salaryMinHkdMonthly()
                        : JsonOptional.absent());
        Integer max = mergeOptionalInt(
                current != null ? current.salaryMaxHkdMonthly() : null,
                request.fields().isDefined() && request.fields().value() != null
                        ? request.fields().value().salaryMaxHkdMonthly()
                        : JsonOptional.absent());
        if (min != null && max != null && min > max) {
            errors.add(new FieldError("fields.salaryMaxHkdMonthly", "LESS_THAN_MIN"));
        }
        if (request.languageRequirements().isDefined() && request.languageRequirements().value() != null) {
            validateLanguageRequirements(request.languageRequirements().value(), errors);
        }
        if (request.workRightsRestrictions().isDefined() && request.workRightsRestrictions().value() != null) {
            validateWorkRights(request.workRightsRestrictions().value(), errors);
        }
        if (request.graduationConditions().isDefined() && request.graduationConditions().value() != null) {
            validateGraduationConditions(request.graduationConditions().value(), errors);
        }
        if (request.experienceCaps().isDefined() && request.experienceCaps().value() != null) {
            validateExperienceCaps(request.experienceCaps().value(), errors);
        }
        if (request.requirements().isDefined() && request.requirements().value() != null) {
            for (int i = 0; i < request.requirements().value().size(); i++) {
                var r = request.requirements().value().get(i);
                if (r.text() == null || r.text().isBlank()) {
                    errors.add(new FieldError("requirements[" + i + "].text", "BLANK"));
                }
                checkEnum("requirements[" + i + "].priority", r.priority(), PRIORITIES, errors);
            }
        }
        failIfAny(errors);
    }

    private static Integer mergeOptionalInt(Integer current, JsonOptional<Integer> patch) {
        if (!patch.isDefined()) {
            return current;
        }
        return patch.value();
    }

    private static void validateFieldsCreate(JobFields f, List<FieldError> errors) {
        checkEnum("fields.posterType", f.posterType(), POSTER_TYPES, errors);
        checkEnum("fields.workMode", f.workMode(), WORK_MODES, errors);
        checkEnum("fields.employmentType", f.employmentType(), EMPLOYMENT_TYPES, errors);
        checkEnum("fields.experienceLevel", f.experienceLevel(), EXPERIENCE_LEVELS, errors);
        if (f.salaryMinHkdMonthly() != null
                && f.salaryMaxHkdMonthly() != null
                && f.salaryMinHkdMonthly() > f.salaryMaxHkdMonthly()) {
            errors.add(new FieldError("fields.salaryMaxHkdMonthly", "LESS_THAN_MIN"));
        }
    }

    private static void validateListsOnCreate(CreateJobRequest request, List<FieldError> errors) {
        if (request.languageRequirements() != null) {
            validateLanguageRequirements(request.languageRequirements(), errors);
        }
        if (request.workRightsRestrictions() != null) {
            validateWorkRights(request.workRightsRestrictions(), errors);
        }
        if (request.graduationConditions() != null) {
            validateGraduationConditions(request.graduationConditions(), errors);
        }
        if (request.experienceCaps() != null) {
            validateExperienceCaps(request.experienceCaps(), errors);
        }
        if (request.requirements() != null) {
            for (int i = 0; i < request.requirements().size(); i++) {
                var r = request.requirements().get(i);
                if (r.text() == null || r.text().isBlank()) {
                    errors.add(new FieldError("requirements[" + i + "].text", "BLANK"));
                }
                checkEnum("requirements[" + i + "].priority", r.priority(), PRIORITIES, errors);
            }
        }
    }

    private static void validateLanguageRequirements(
            List<CreateJobRequest.LanguageRequirementInput> list, List<FieldError> errors) {
        for (int i = 0; i < list.size(); i++) {
            var r = list.get(i);
            if (r.language() == null || r.language().isBlank()) {
                errors.add(new FieldError("languageRequirements[" + i + "].language", "BLANK"));
            }
            checkEnum("languageRequirements[" + i + "].level", r.level(), LANGUAGE_LEVELS, errors);
        }
    }

    private static void validateWorkRights(
            List<CreateJobRequest.WorkRightsRestrictionInput> list, List<FieldError> errors) {
        for (int i = 0; i < list.size(); i++) {
            var r = list.get(i);
            String prefix = "workRightsRestrictions[" + i + "]";
            if (r.kind() == null || r.kind().isBlank()) {
                errors.add(new FieldError(prefix + ".kind", "REQUIRED"));
            } else {
                checkEnum(prefix + ".kind", r.kind(), WORK_RIGHTS_KINDS, errors);
            }
        }
    }

    private static void validateGraduationConditions(
            List<CreateJobRequest.GraduationConditionInput> list, List<FieldError> errors) {
        for (int i = 0; i < list.size(); i++) {
            var r = list.get(i);
            String prefix = "graduationConditions[" + i + "]";
            if (r.acceptsExpected() == null) {
                errors.add(new FieldError(prefix + ".acceptsExpected", "REQUIRED"));
            }
            if (r.windowKind() == null || r.windowKind().isBlank()) {
                errors.add(new FieldError(prefix + ".windowKind", "REQUIRED"));
            } else {
                checkEnum(prefix + ".windowKind", r.windowKind(), GRADUATION_WINDOW_KINDS, errors);
            }
            checkEnum(prefix + ".degreeLevel", r.degreeLevel(), DEGREE_LEVELS, errors);
            parseIsoDate(prefix + ".referenceDate", r.referenceDate(), errors);
            LocalDate from = parseIsoDate(prefix + ".dateFrom", r.dateFrom(), errors);
            LocalDate to = parseIsoDate(prefix + ".dateTo", r.dateTo(), errors);

            if ("relative".equals(r.windowKind())) {
                if (r.relativeMonths() == null) {
                    errors.add(new FieldError(prefix + ".relativeMonths", "REQUIRED"));
                } else if (r.relativeMonths() < 0) {
                    errors.add(new FieldError(prefix + ".relativeMonths", "NEGATIVE"));
                }
            } else if ("cohort".equals(r.windowKind())) {
                if (r.cohortYear() == null) {
                    errors.add(new FieldError(prefix + ".cohortYear", "REQUIRED"));
                } else if (r.cohortYear() < 1900 || r.cohortYear() > 2100) {
                    errors.add(new FieldError(prefix + ".cohortYear", "INVALID_YEAR"));
                }
            } else if ("date_range".equals(r.windowKind())) {
                if (r.dateFrom() == null && r.dateTo() == null) {
                    errors.add(new FieldError(prefix + ".dateFrom", "REQUIRED"));
                }
                if (from != null && to != null && from.isAfter(to)) {
                    errors.add(new FieldError(prefix + ".dateTo", "INVALID_RANGE"));
                }
            }
        }
    }

    private static void validateExperienceCaps(
            List<CreateJobRequest.ExperienceCapInput> list, List<FieldError> errors) {
        for (int i = 0; i < list.size(); i++) {
            var r = list.get(i);
            String prefix = "experienceCaps[" + i + "]";
            if (r.maxMonths() == null) {
                errors.add(new FieldError(prefix + ".maxMonths", "REQUIRED"));
            } else if (r.maxMonths() < 0) {
                errors.add(new FieldError(prefix + ".maxMonths", "NEGATIVE"));
            }
        }
    }

    private static LocalDate parseIsoDate(String field, String value, List<FieldError> errors) {
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException ex) {
            errors.add(new FieldError(field, "INVALID_DATE"));
            return null;
        }
    }

    private static void checkOptionalEnum(
            String field, JsonOptional<String> optional, Set<String> allowed, List<FieldError> errors) {
        if (!optional.isDefined() || optional.value() == null) {
            return;
        }
        checkEnum(field, optional.value(), allowed, errors);
    }

    static void checkEnum(String field, String value, Set<String> allowed, List<FieldError> errors) {
        if (value != null && !allowed.contains(value)) {
            errors.add(new FieldError(field, "UNSUPPORTED_VALUE"));
        }
    }

    static void validateHttpUrl(String field, String url, List<FieldError> errors) {
        try {
            URI uri = URI.create(url);
            String scheme = uri.getScheme();
            if (scheme == null || (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https"))) {
                errors.add(new FieldError(field, "INVALID_URL"));
            }
        } catch (Exception e) {
            errors.add(new FieldError(field, "INVALID_URL"));
        }
    }

    private static void failIfAny(List<FieldError> errors) {
        if (!errors.isEmpty()) {
            throw new ValidationFailure(errors);
        }
    }
}
