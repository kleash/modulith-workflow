package com.modulith.workflow.platform.error;

import org.springframework.http.HttpStatus;

import java.util.List;

public class OpsException extends RuntimeException {

    private final String errorCode;
    private final HttpStatus status;
    private final List<String> details;

    public OpsException(String errorCode, HttpStatus status, String message, List<String> details) {
        super(message);
        this.errorCode = errorCode;
        this.status = status;
        this.details = details;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public List<String> getDetails() {
        return details;
    }
}
