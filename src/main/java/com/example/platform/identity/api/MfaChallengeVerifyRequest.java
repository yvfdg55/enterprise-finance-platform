package com.example.platform.identity.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record MfaChallengeVerifyRequest(
        @NotBlank @Pattern(regexp = "(?:[0-9]{6}|[A-Za-z0-9_-]{43})") String code,
        @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{43}") String challengeId) {
}
