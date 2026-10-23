package com.example.platform.kyc.domain;

import java.util.EnumSet;

public enum KycDocumentStatus {
    UPLOADED,
    PROCESSING,
    PENDING_REVIEW,
    VERIFIED,
    REJECTED,
    NEEDS_RESUBMISSION;

    public boolean canTransitionTo(KycDocumentStatus next) {
        return switch (this) {
            case UPLOADED -> next == PROCESSING;
            case PROCESSING -> EnumSet.of(PENDING_REVIEW, NEEDS_RESUBMISSION).contains(next);
            case PENDING_REVIEW -> EnumSet.of(VERIFIED, REJECTED, NEEDS_RESUBMISSION).contains(next);
            case VERIFIED, REJECTED, NEEDS_RESUBMISSION -> false;
        };
    }
}
