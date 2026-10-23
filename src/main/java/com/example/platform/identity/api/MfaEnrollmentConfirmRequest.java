package com.example.platform.identity.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record MfaEnrollmentConfirmRequest(
        @NotBlank @Pattern(regexp = "[0-9]{6}") String code) {
}
