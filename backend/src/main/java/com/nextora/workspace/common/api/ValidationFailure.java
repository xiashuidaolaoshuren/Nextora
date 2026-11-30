package com.nextora.workspace.common.api;

import java.util.List;

public class ValidationFailure extends RuntimeException {

    private final List<FieldError> errors;

    public ValidationFailure(List<FieldError> errors) {
        super("VALIDATION_FAILED");
        this.errors = List.copyOf(errors);
    }

    public List<FieldError> errors() {
        return errors;
    }
}
