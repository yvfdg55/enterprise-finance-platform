package com.example.platform.privacy.domain;

import java.time.Instant;
import java.util.UUID;

public record PrivacyRetentionPolicy(
        UUID policyId,
        String categoryCode,
        int version,
        String status,
        PrivacyRetentionMode retentionMode,
        Integer retentionDays,
        PrivacyDispositionAction dispositionAction,
        String policyReferenceCode,
        UUID proposedByUserId,
        Instant proposedAt,
        UUID approvedByUserId,
        Instant approvedAt,
        String reasonCode) {
}
