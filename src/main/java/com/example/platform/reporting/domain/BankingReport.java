package com.example.platform.reporting.domain;

import java.time.Instant;
import java.util.List;

public record BankingReport(Instant generatedAt, String timezone, boolean sensitiveDataExcluded,
        List<ReportSection> sections, ReconciliationSummary reconciliation) {
    public BankingReport { sections = List.copyOf(sections); }
}
