package com.example.platform.privacy.api;

import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record LegalHoldRequest(
        @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_-]{0,63}") String categoryCode,
        @Pattern(regexp = "[A-Z][A-Z0-9_-]{0,63}") String resourceType,
        UUID resourceId,
        UUID subjectUserId,
        @NotBlank @Pattern(regexp = "[A-Z0-9][A-Z0-9._:/-]{0,127}") String legalReferenceCode,
        @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_-]{0,63}") String holdReasonCode) {
}
