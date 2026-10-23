package com.example.platform.workflow.domain;

import org.springframework.http.HttpStatus;

public final class WorkflowException extends RuntimeException {

    private final HttpStatus status;
    private final String errorCode;
    private final String messageKey;

    public WorkflowException(HttpStatus status, String errorCode, String messageKey) {
        super(errorCode);
        this.status = status;
        this.errorCode = errorCode;
        this.messageKey = messageKey;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public String getMessageKey() {
        return messageKey;
    }
}
