package com.example.platform.privacy.application;

import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

@Component
public class PrivacyRedactor {

    private static final Pattern SECRET_ASSIGNMENT = Pattern.compile(
            "(?i)(password|passphrase|token|authorization|secret|otp|mfa|api[_-]?key)(\\s*[:=]\\s*)([^\\s,;]+)");
    private static final Pattern NATIONAL_ID = Pattern.compile("(?<![0-9])[0-9]{14}(?![0-9])");
    private static final Pattern EMAIL = Pattern.compile("(?i)(?<![A-Z0-9._%+-])[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}");
    private static final Pattern LONG_BLOB = Pattern.compile("(?<![A-Za-z0-9])[A-Za-z0-9+/=_-]{96,}(?![A-Za-z0-9])");

    public String redact(String value) {
        if (value == null || value.isEmpty()) {
            return value;
        }
        String safe = SECRET_ASSIGNMENT.matcher(value).replaceAll("$1$2[REDACTED]");
        safe = NATIONAL_ID.matcher(safe).replaceAll("[REDACTED_NATIONAL_ID]");
        safe = EMAIL.matcher(safe).replaceAll("[REDACTED_EMAIL]");
        return LONG_BLOB.matcher(safe).replaceAll("[REDACTED_BLOB]");
    }
}
