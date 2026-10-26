package com.example.platform.deposit.domain;

import org.springframework.http.HttpStatus;

public class TermDepositException extends RuntimeException {
    private final HttpStatus status;
    private final String code;
    private final String messageKey;

    public TermDepositException(HttpStatus status, String code, String messageKey) {
        super(code);
        this.status = status;
        this.code = code;
        this.messageKey = messageKey;
    }

    public HttpStatus status() { return status; }
    public String code() { return code; }
    public String messageKey() { return messageKey; }
}
