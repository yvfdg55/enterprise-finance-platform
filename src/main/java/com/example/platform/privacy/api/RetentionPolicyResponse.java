package com.example.platform.privacy.api;

import java.time.Instant;
import java.util.UUID;

import com.example.platform.privacy.domain.PrivacyDispositionAction;
import com.example.platform.privacy.domain.PrivacyRetentionMode;
import com.example.platform.privacy.domain.PrivacyRetentionPolicy;

public record RetentionPolicyResponse(UUID policyId, String categoryCode, int version, String status,
        PrivacyRetentionMode retentionMode, Integer retentionDays, PrivacyDispositionAction dispositionAction,
        String policyReferenceCode, UUID proposedByUserId, Instant proposedAt, UUID approvedByUserId,
        Instant approvedAt, String reasonCode) {
    public static RetentionPolicyResponse from(PrivacyRetentionPolicy policy) {
        return new RetentionPolicyResponse(policy.policyId(), policy.categoryCode(), policy.version(), policy.status(),
                policy.retentionMode(), policy.retentionDays(), policy.dispositionAction(),
                policy.policyReferenceCode(), policy.proposedByUserId(), policy.proposedAt(),
                policy.approvedByUserId(), policy.approvedAt(), policy.reasonCode());
    }
}
