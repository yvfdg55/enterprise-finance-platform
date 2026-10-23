package com.example.platform.privacy.api;

import com.example.platform.privacy.domain.PrivacyDispositionAction;
import com.example.platform.privacy.domain.PrivacyRetentionMode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

public record RetentionPolicyProposalRequest(
        @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_-]{0,63}") String categoryCode,
        @NotNull PrivacyRetentionMode retentionMode,
        @Positive @PositiveOrZero Integer retentionDays,
        @NotNull PrivacyDispositionAction dispositionAction,
        @NotBlank @Pattern(regexp = "[A-Z0-9][A-Z0-9._:/-]{0,127}") String policyReferenceCode,
        @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_-]{0,63}") String reasonCode) {
}
