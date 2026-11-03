package com.example.platform.reconciliation.domain;

import java.time.Instant;
import java.util.UUID;

public record ReconciliationRunSummary(
        UUID runId,
        Instant startedAt,
        Instant finishedAt,
        String transactionIsolation,
        boolean transactionReadOnly,
        Instant snapshotAt,
        int enabledRuleCount,
        int queryCount,
        int findingCount,
        boolean cleanForEnabledRules) {
}
