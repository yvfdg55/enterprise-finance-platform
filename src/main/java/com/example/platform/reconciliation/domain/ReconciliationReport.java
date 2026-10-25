package com.example.platform.reconciliation.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ReconciliationReport(
        UUID reconciliationRunId,
        Instant startedAt,
        Instant finishedAt,
        String transactionIsolation,
        boolean transactionReadOnly,
        Instant snapshotAt,
        int enabledRuleCount,
        int queryCount,
        List<String> enabledRuleIds,
        List<String> blockedRuleIds,
        List<ReconciliationFinding> findings) {

    public boolean cleanForEnabledRules() {
        return findings.isEmpty();
    }
}
