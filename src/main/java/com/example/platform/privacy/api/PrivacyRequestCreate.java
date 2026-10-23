package com.example.platform.privacy.api;

import java.util.UUID;

import com.example.platform.privacy.domain.PrivacyRequestType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record PrivacyRequestCreate(
        @NotNull PrivacyRequestType requestType,
        @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_-]{0,63}") String resourceType,
        @NotNull UUID resourceId,
        @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_-]{0,63}") String reasonCode) {
}
