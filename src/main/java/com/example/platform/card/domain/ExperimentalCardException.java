package com.example.platform.card.domain;

import org.springframework.http.HttpStatus;

public class ExperimentalCardException extends RuntimeException {
    private final HttpStatus status;
    private final String code;
    private final String messageKey;

    public ExperimentalCardException(HttpStatus status, String code, String messageKey) {
        super(code);
        this.status = status;
        this.code = code;
        this.messageKey = messageKey;
    }

    public HttpStatus status() { return status; }
    public String code() { return code; }
    public String messageKey() { return messageKey; }
}
