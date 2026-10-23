package com.example.platform.kyc.domain;

import java.time.Instant;
import java.util.UUID;

public record KycReviewRecord(
        UUID id,
        UUID documentId,
        UUID applicantUserId,
        UUID reviewerUserId,
        KycDocumentDecision recommendation,
        KycReviewReason reason,
        ApprovalStatus approvalStatus,
        UUID approverUserId,
        Instant createdAt,
        Instant decidedAt) {

    public enum ApprovalStatus {
        PENDING,
        APPROVED,
        DECLINED
    }
}
