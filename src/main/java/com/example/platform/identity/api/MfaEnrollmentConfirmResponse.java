package com.example.platform.identity.api;

import java.util.List;

public record MfaEnrollmentConfirmResponse(boolean enabled, List<String> recoveryCodes) {
}
