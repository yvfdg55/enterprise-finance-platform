package com.example.platform.accounts.domain;

import org.springframework.http.HttpStatus;

public class CustomerAccountException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final String messageKey;

    public CustomerAccountException(HttpStatus status, String code, String messageKey) {
        super(code);
        this.status = status;
        this.code = code;
        this.messageKey = messageKey;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public String messageKey() {
        return messageKey;
    }
}
