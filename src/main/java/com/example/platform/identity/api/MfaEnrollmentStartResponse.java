package com.example.platform.identity.api;

import java.time.Instant;

public record MfaEnrollmentStartResponse(String secret, String otpauthUri, Instant expiresAt) {
}
