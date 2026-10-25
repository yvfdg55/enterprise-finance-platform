package com.example.platform.compliance.api;

import java.util.UUID;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public final class ComplianceRequests {
    private ComplianceRequests() {}
    public record RiskProposal(@NotNull UUID customerProfileId,
            @NotBlank @Pattern(regexp="UNASSESSED|LOW|MEDIUM|HIGH") String riskLevel,
            @NotBlank @Pattern(regexp="[A-Z][A-Z0-9_-]{0,63}") String reasonCode) {}
    public record ReviewOpening(@NotNull UUID customerProfileId,
            @NotBlank @Pattern(regexp="KYC_REFRESH|AML_ALERT|MANUAL_REVIEW") String caseType,
            @NotBlank @Pattern(regexp="[A-Z][A-Z0-9_-]{0,63}") String reasonCode) {}
    public record Decision(@NotBlank @Pattern(regexp="[A-Z][A-Z0-9_-]{0,63}") String decisionCode) {}
    public record RestrictionPlacement(@NotNull UUID customerProfileId, @NotNull UUID sourceReviewCaseId,
            @NotBlank @Pattern(regexp="ACCOUNT_OPENING|OUTBOUND_TRANSFER|FULL_SERVICE") String restrictionType,
            @NotBlank @Pattern(regexp="[A-Z][A-Z0-9_-]{0,63}") String reasonCode) {}
    public record RestrictionRelease(@NotBlank @Pattern(regexp="[A-Z][A-Z0-9_-]{0,63}") String reasonCode) {}
}
