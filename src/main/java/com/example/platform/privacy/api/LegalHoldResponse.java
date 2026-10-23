package com.example.platform.privacy.api;

import java.time.Instant;
import java.util.UUID;

import com.example.platform.privacy.domain.PrivacyLegalHoldRecord;

public record LegalHoldResponse(UUID holdId, String categoryCode, String resourceType, UUID resourceId,
        UUID subjectUserId, String legalReferenceCode, String holdReasonCode, boolean active,
        UUID placedByUserId, Instant placedAt, UUID clearedByUserId, Instant clearedAt, String clearReasonCode) {
    public static LegalHoldResponse from(PrivacyLegalHoldRecord hold) {
        return new LegalHoldResponse(hold.holdId(), hold.categoryCode(), hold.resourceType(), hold.resourceId(),
                hold.subjectUserId(), hold.legalReferenceCode(), hold.holdReasonCode(), hold.active(),
                hold.placedByUserId(), hold.placedAt(), hold.clearedByUserId(), hold.clearedAt(), hold.clearReasonCode());
    }
}
