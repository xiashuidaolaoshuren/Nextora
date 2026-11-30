package com.nextora.workspace.job;

import com.nextora.workspace.common.api.FieldError;
import com.nextora.workspace.common.api.JsonOptional;
import com.nextora.workspace.common.api.ValidationFailure;

import java.net.URI;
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
            for (int i = 0; i < request.languageRequirements().size(); i++) {
                var r = request.languageRequirements().get(i);
                if (r.language() == null || r.language().isBlank()) {
                    errors.add(new FieldError("languageRequirements[" + i + "].language", "BLANK"));
                }
                checkEnum("languageRequirements[" + i + "].level", r.level(), LANGUAGE_LEVELS, errors);
            }
        }
        if (request.workRightsRestrictions() != null) {
            for (int i = 0; i < request.workRightsRestrictions().size(); i++) {
                var r = request.workRightsRestrictions().get(i);
                checkEnum("workRightsRestrictions[" + i + "].kind", r.kind(), WORK_RIGHTS_KINDS, errors);
            }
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
