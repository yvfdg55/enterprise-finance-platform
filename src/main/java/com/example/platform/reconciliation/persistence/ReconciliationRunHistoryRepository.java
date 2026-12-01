package com.example.platform.reconciliation.persistence;

import com.example.platform.reconciliation.domain.ReconciliationFinding;
import com.example.platform.reconciliation.domain.ReconciliationReport;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class ReconciliationRunHistoryRepository {

    private final JdbcTemplate jdbc;

    public ReconciliationRunHistoryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Stores an immutable snapshot after the read-only reconciliation transaction has completed. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void store(ReconciliationReport report) {
        jdbc.update("""
                INSERT INTO reconciliation_runs(
                    run_id, started_at, finished_at, snapshot_at, transaction_isolation,
                    transaction_read_only, enabled_rule_count, query_count, finding_count,
                    clean_for_enabled_rules)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, report.reconciliationRunId(), java.sql.Timestamp.from(report.startedAt()),
                java.sql.Timestamp.from(report.finishedAt()), java.sql.Timestamp.from(report.snapshotAt()),
                report.transactionIsolation(), report.transactionReadOnly(), report.enabledRuleCount(),
                report.queryCount(), report.findings().size(), report.cleanForEnabledRules());

        for (ReconciliationFinding finding : report.findings()) {
            jdbc.update("""
                    INSERT INTO reconciliation_findings(
                        finding_id, run_id, detected_at, rule_id, discrepancy_code, severity,
                        classification, record_type, record_id, evidence,
                        manual_investigation_required, message_key, explanation)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, java.util.UUID.randomUUID(), finding.reconciliationRunId(),
                    java.sql.Timestamp.from(finding.detectedAt()),
                    finding.ruleId(), finding.discrepancyCode(), finding.severity(), finding.classification(),
                    finding.recordType(), finding.recordId(), finding.evidence(), finding.manualInvestigationRequired(),
                    finding.messageKey(), finding.explanation());
        }
    }
}
