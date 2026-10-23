package com.example.platform.audit.domain;

public class AuditQueryException extends RuntimeException {
    public AuditQueryException() {
        super("Audit query is invalid");
    }
}
