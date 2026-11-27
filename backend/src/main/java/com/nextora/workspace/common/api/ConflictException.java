package com.nextora.workspace.common.api;

public class ConflictException extends RuntimeException {

    private final String code;
    private final String currentStatus;
    private final Long statusRevision;

    public ConflictException(String code) {
        this(code, null, null);
    }

    public ConflictException(String code, String currentStatus, Long statusRevision) {
        super(code);
        this.code = code;
        this.currentStatus = currentStatus;
        this.statusRevision = statusRevision;
    }

    public String code() {
        return code;
    }

    public String currentStatus() {
        return currentStatus;
    }

    public Long statusRevision() {
        return statusRevision;
    }
}
