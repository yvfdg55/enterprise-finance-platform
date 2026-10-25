package com.example.platform.compliance.domain;

import java.time.Instant;
import java.util.UUID;

public final class ComplianceRecords {
    private ComplianceRecords() {}
    public record RiskAssessment(UUID assessmentId, UUID customerProfileId, String riskLevel, String status,
            String reasonCode, String decisionCode, UUID proposedByUserId, UUID approvedByUserId,
            Instant createdAt, Instant decidedAt) {}
    public record ReviewCase(UUID reviewCaseId, UUID customerProfileId, String caseType, String status,
            String reasonCode, String decisionCode, UUID openedByUserId, UUID decidedByUserId,
            Instant createdAt, Instant decidedAt) {}
    public record Restriction(UUID restrictionId, UUID customerProfileId, String restrictionType, String status,
            String reasonCode, UUID sourceReviewCaseId, UUID placedByUserId, UUID releasedByUserId,
            Instant placedAt, Instant releasedAt, String releaseReasonCode) {}
}
