package com.example.platform.transfer.domain;

import org.springframework.http.HttpStatus;

public class InternalTransferException extends RuntimeException {
    private final HttpStatus status;
    private final String code;
    private final String messageKey;

    public InternalTransferException(HttpStatus status, String code, String messageKey) {
        super(code);
        this.status = status;
        this.code = code;
        this.messageKey = messageKey;
    }

    public HttpStatus status() { return status; }
    public String code() { return code; }
    public String messageKey() { return messageKey; }
}
