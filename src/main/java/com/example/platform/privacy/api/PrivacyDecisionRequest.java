package com.example.platform.privacy.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record PrivacyDecisionRequest(
        @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_-]{0,63}") String reasonCode) {
}
