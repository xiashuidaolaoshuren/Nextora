package com.nextora.workspace.common.api;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiProblem(
        String type,
        String title,
        int status,
        String code,
        String instance,
        List<FieldError> errors,
        String currentStatus,
        Long statusRevision) {

    public ApiProblem(String type, String title, int status, String code, String instance) {
        this(type, title, status, code, instance, null, null, null);
    }

    public ApiProblem(
            String type, String title, int status, String code, String instance, List<FieldError> errors) {
        this(type, title, status, code, instance, errors, null, null);
    }
}
