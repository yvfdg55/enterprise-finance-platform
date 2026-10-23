package com.example.platform.transactionengine.domain;

import org.springframework.http.HttpStatus;

public class FinancialOperationException extends RuntimeException {

    private final HttpStatus status;
    private final String errorCode;
    private final String messageKey;

    public FinancialOperationException(HttpStatus status, String errorCode, String messageKey) {
        super(errorCode);
        this.status = status;
        this.errorCode = errorCode;
        this.messageKey = messageKey;
    }

    public HttpStatus status() {
        return status;
    }

    public String errorCode() {
        return errorCode;
    }

    public String messageKey() {
        return messageKey;
    }
}
