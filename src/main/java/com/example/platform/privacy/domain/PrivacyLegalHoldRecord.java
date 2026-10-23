package com.example.platform.privacy.domain;

import java.time.Instant;
import java.util.UUID;

public record PrivacyLegalHoldRecord(
        UUID holdId,
        String categoryCode,
        String resourceType,
        UUID resourceId,
        UUID subjectUserId,
        String legalReferenceCode,
        String holdReasonCode,
        boolean active,
        UUID placedByUserId,
        Instant placedAt,
        UUID clearedByUserId,
        Instant clearedAt,
        String clearReasonCode) {
}
