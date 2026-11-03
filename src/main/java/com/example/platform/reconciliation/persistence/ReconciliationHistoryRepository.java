package com.example.platform.reconciliation.persistence;

import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;

import com.example.platform.reconciliation.domain.ReconciliationFinding;
import com.example.platform.reconciliation.domain.ReconciliationReport;
import com.example.platform.reconciliation.domain.ReconciliationRunSummary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class ReconciliationHistoryRepository {
    private final JdbcTemplate jdbc;

    public ReconciliationHistoryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void save(ReconciliationReport report) {
        jdbc.update("""
                INSERT INTO reconciliation_runs(
                    run_id, started_at, finished_at, transaction_isolation, transaction_read_only,
                    snapshot_at, enabled_rule_count, query_count, finding_count, clean_for_enabled_rules)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (run_id) DO NOTHING
                """,
                report.reconciliationRunId(), Timestamp.from(report.startedAt()), Timestamp.from(report.finishedAt()),
                report.transactionIsolation(), report.transactionReadOnly(),
                report.snapshotAt() == null ? null : Timestamp.from(report.snapshotAt()),
                report.enabledRuleCount(), report.queryCount(), report.findings().size(), report.cleanForEnabledRules());

        for (ReconciliationFinding finding : report.findings()) {
            jdbc.update("""
                    INSERT INTO reconciliation_findings(
                        finding_id, run_id, detected_at, rule_id, discrepancy_code, severity, classification,
                        record_type, record_id, evidence, manual_investigation_required, message_key, explanation)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (run_id, rule_id, discrepancy_code, record_type, record_id) DO NOTHING
                    """,
                    UUID.randomUUID(), finding.reconciliationRunId(), Timestamp.from(finding.detectedAt()),
                    finding.ruleId(), finding.discrepancyCode(), finding.severity(), finding.classification(),
                    finding.recordType(), finding.recordId(), finding.evidence(), finding.manualInvestigationRequired(),
                    finding.messageKey(), finding.explanation());
        }
    }

    @Transactional(readOnly = true)
    public List<ReconciliationRunSummary> latest(int limit) {
        if (limit < 1 || limit > 200) {
            throw new IllegalArgumentException("limit must be between 1 and 200");
        }
        return jdbc.query("""
                SELECT run_id, started_at, finished_at, transaction_isolation, transaction_read_only,
                       snapshot_at, enabled_rule_count, query_count, finding_count, clean_for_enabled_rules
                FROM reconciliation_runs
                ORDER BY finished_at DESC
                LIMIT ?
                """, (rs, row) -> new ReconciliationRunSummary(
                rs.getObject("run_id", UUID.class),
                rs.getTimestamp("started_at").toInstant(),
                rs.getTimestamp("finished_at").toInstant(),
                rs.getString("transaction_isolation"),
                rs.getBoolean("transaction_read_only"),
                rs.getTimestamp("snapshot_at") == null ? null : rs.getTimestamp("snapshot_at").toInstant(),
                rs.getInt("enabled_rule_count"),
                rs.getInt("query_count"),
                rs.getInt("finding_count"),
                rs.getBoolean("clean_for_enabled_rules")), limit);
    }
}
