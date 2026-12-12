package com.nextora.workspace.common.api;

import org.springframework.http.HttpStatus;

/** Failure whose only public details are a status and a machine-readable code. */
public final class RequestFailure extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    public RequestFailure(HttpStatus status, String code) {
        super(code);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() { return status; }
    public String code() { return code; }
}
