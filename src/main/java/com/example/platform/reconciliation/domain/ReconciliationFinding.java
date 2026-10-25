package com.example.platform.reconciliation.domain;

import java.time.Instant;
import java.util.UUID;

public record ReconciliationFinding(
        UUID reconciliationRunId,
        Instant detectedAt,
        String ruleId,
        String discrepancyCode,
        String severity,
        String classification,
        String recordType,
        String recordId,
        String evidence,
        boolean manualInvestigationRequired,
        String messageKey,
        String explanation) {
}
