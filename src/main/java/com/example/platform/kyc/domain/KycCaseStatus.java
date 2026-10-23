package com.example.platform.kyc.domain;

import java.util.EnumSet;
import java.util.Set;

public enum KycCaseStatus {
    DRAFT,
    SUBMITTED,
    APPROVED,
    REJECTED,
    NEEDS_RESUBMISSION;

    public boolean canTransitionTo(KycCaseStatus next) {
        return switch (this) {
            case DRAFT -> next == SUBMITTED;
            case SUBMITTED -> EnumSet.of(APPROVED, REJECTED, NEEDS_RESUBMISSION).contains(next);
            case NEEDS_RESUBMISSION -> next == SUBMITTED;
            case APPROVED -> next == NEEDS_RESUBMISSION;
            case REJECTED -> false;
        };
    }
}
