package com.example.platform.compliance.domain;

public class ComplianceException extends RuntimeException {
    private final String code;
    public ComplianceException(String code, String message) { super(message); this.code = code; }
    public String code() { return code; }
}
