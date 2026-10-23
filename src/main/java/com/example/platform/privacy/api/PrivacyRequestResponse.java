package com.example.platform.privacy.api;

import java.time.Instant;
import java.util.UUID;

import com.example.platform.privacy.domain.PrivacyDataRequestRecord;
import com.example.platform.privacy.domain.PrivacyRequestStatus;
import com.example.platform.privacy.domain.PrivacyRequestType;

public record PrivacyRequestResponse(UUID requestId, PrivacyRequestType requestType, String categoryCode,
        String resourceType, UUID resourceId, UUID subjectUserId, UUID requestedByUserId, String reasonCode,
        PrivacyRequestStatus status, Instant createdAt, UUID decidedByUserId, Instant decidedAt,
        String decisionReasonCode, UUID fulfilledByUserId, Instant fulfilledAt, String fulfillmentCode) {
    public static PrivacyRequestResponse from(PrivacyDataRequestRecord request) {
        return new PrivacyRequestResponse(request.requestId(), request.requestType(), request.categoryCode(),
                request.resourceType(), request.resourceId(), request.subjectUserId(), request.requestedByUserId(),
                request.reasonCode(), request.status(), request.createdAt(), request.decidedByUserId(),
                request.decidedAt(), request.decisionReasonCode(), request.fulfilledByUserId(),
                request.fulfilledAt(), request.fulfillmentCode());
    }
}
