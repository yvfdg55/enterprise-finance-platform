package com.example.platform.privacy.domain;

import java.time.Instant;
import java.util.UUID;

public record PrivacyDataRequestRecord(
        UUID requestId,
        PrivacyRequestType requestType,
        String categoryCode,
        String resourceType,
        UUID resourceId,
        UUID subjectUserId,
        UUID requestedByUserId,
        String reasonCode,
        PrivacyRequestStatus status,
        Instant createdAt,
        UUID decidedByUserId,
        Instant decidedAt,
        String decisionReasonCode,
        UUID fulfilledByUserId,
        Instant fulfilledAt,
        String fulfillmentCode) {
}
