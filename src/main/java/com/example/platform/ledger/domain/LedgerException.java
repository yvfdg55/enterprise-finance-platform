package com.example.platform.ledger.domain;

import org.springframework.http.HttpStatus;

public final class LedgerException extends RuntimeException {

    private final HttpStatus status;
    private final String errorCode;
    private final String messageKey;

    public LedgerException(HttpStatus status, String errorCode, String messageKey) {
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
