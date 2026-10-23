package com.example.platform.kyc.domain;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class KycStateTransitionTests {

    @Test
    void everyCaseStatusPairMatchesTheExplicitTransitionMatrix() {
        Map<KycCaseStatus, Set<KycCaseStatus>> allowed = new EnumMap<>(KycCaseStatus.class);
        allowed.put(KycCaseStatus.DRAFT, EnumSet.of(KycCaseStatus.SUBMITTED));
        allowed.put(KycCaseStatus.SUBMITTED,
                EnumSet.of(KycCaseStatus.APPROVED, KycCaseStatus.REJECTED, KycCaseStatus.NEEDS_RESUBMISSION));
        allowed.put(KycCaseStatus.NEEDS_RESUBMISSION, EnumSet.of(KycCaseStatus.SUBMITTED));
        allowed.put(KycCaseStatus.APPROVED, EnumSet.of(KycCaseStatus.NEEDS_RESUBMISSION));
        allowed.put(KycCaseStatus.REJECTED, EnumSet.noneOf(KycCaseStatus.class));

        for (KycCaseStatus from : KycCaseStatus.values()) {
            for (KycCaseStatus to : KycCaseStatus.values()) {
                assertEquals(allowed.get(from).contains(to), from.canTransitionTo(to), from + " -> " + to);
            }
        }
    }

    @Test
    void everyDocumentStatusPairMatchesTheExplicitTransitionMatrix() {
        Map<KycDocumentStatus, Set<KycDocumentStatus>> allowed = new EnumMap<>(KycDocumentStatus.class);
        allowed.put(KycDocumentStatus.UPLOADED, EnumSet.of(KycDocumentStatus.PROCESSING));
        allowed.put(KycDocumentStatus.PROCESSING,
                EnumSet.of(KycDocumentStatus.PENDING_REVIEW, KycDocumentStatus.NEEDS_RESUBMISSION));
        allowed.put(KycDocumentStatus.PENDING_REVIEW,
                EnumSet.of(KycDocumentStatus.VERIFIED, KycDocumentStatus.REJECTED,
                        KycDocumentStatus.NEEDS_RESUBMISSION));
        allowed.put(KycDocumentStatus.VERIFIED, EnumSet.noneOf(KycDocumentStatus.class));
        allowed.put(KycDocumentStatus.REJECTED, EnumSet.noneOf(KycDocumentStatus.class));
        allowed.put(KycDocumentStatus.NEEDS_RESUBMISSION, EnumSet.noneOf(KycDocumentStatus.class));

        for (KycDocumentStatus from : KycDocumentStatus.values()) {
            for (KycDocumentStatus to : KycDocumentStatus.values()) {
                assertEquals(allowed.get(from).contains(to), from.canTransitionTo(to), from + " -> " + to);
            }
        }
    }
}
