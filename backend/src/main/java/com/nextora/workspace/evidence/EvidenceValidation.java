package com.nextora.workspace.evidence;

import com.nextora.workspace.common.api.FieldError;
import com.nextora.workspace.common.api.ValidationFailure;

import java.time.LocalDate;
import java.time.Year;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

final class EvidenceValidation {

    static final Set<String> KINDS = Set.of("experience", "project", "education", "skill", "certification");

    private EvidenceValidation() {}

    static void validateCreate(EvidenceDtos.CreateRequest request) {
        List<FieldError> errors = new ArrayList<>();
        if (request.kind() == null) {
            errors.add(new FieldError("kind", "MISSING"));
        } else if (!KINDS.contains(request.kind())) {
            errors.add(new FieldError("kind", "INVALID"));
        }
        checkText(errors, "title", request.title(), 200);
        checkText(errors, "description", request.description(), 4000);
        checkOptionalText(errors, "organization", request.organization(), 200);
        checkDate(errors, "startDate", request.startDate());
        checkDate(errors, "endDate", request.endDate());
        if (!errors.isEmpty()) throw new ValidationFailure(errors);
    }

    private static void checkText(List<FieldError> errors, String field, String value, int max) {
        if (value == null || value.isBlank()) {
            errors.add(new FieldError(field, "BLANK"));
        } else if (value.codePointCount(0, value.length()) > max) {
            errors.add(new FieldError(field, "TOO_LONG"));
        }
    }

    private static void checkOptionalText(List<FieldError> errors, String field, String value, int max) {
        if (value == null) return;
        if (value.codePoints().anyMatch(Character::isISOControl)) {
            errors.add(new FieldError(field, "INVALID_TEXT"));
        } else if (value.codePointCount(0, value.length()) > max) {
            errors.add(new FieldError(field, "TOO_LONG"));
        }
    }

    private static void checkDate(List<FieldError> errors, String field, String value) {
        if (value == null) return;
        try {
            switch (value.length()) {
                case 4 -> Year.parse(value);
                case 7 -> YearMonth.parse(value);
                case 10 -> LocalDate.parse(value);
                default -> throw new DateTimeParseException("Unsupported precision", value, 0);
            }
        } catch (DateTimeParseException e) {
            errors.add(new FieldError(field, "INVALID_DATE"));
        }
    }
}
