package com.example.platform.kyc.api;

import java.time.Instant;
import java.util.UUID;

import com.example.platform.kyc.domain.KycReviewRecord;

public record KycReviewResponse(
        UUID id,
        UUID documentId,
        String recommendation,
        String approvalStatus,
        Instant createdAt,
        Instant decidedAt) {

    public static KycReviewResponse from(KycReviewRecord review) {
        return new KycReviewResponse(review.id(), review.documentId(), review.recommendation().name(),
                review.approvalStatus().name(), review.createdAt(), review.decidedAt());
    }
}
